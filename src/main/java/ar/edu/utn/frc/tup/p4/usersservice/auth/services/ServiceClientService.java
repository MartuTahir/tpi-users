package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.ServiceClient;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.ServiceClientRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.tokens.TokenClaims;
import ar.edu.utn.frc.tup.p4.usersservice.config.ScopeCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.UniformCostPasswordVerifier;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Authenticates service clients and validates token scope and audience. */
@Service
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass"}) // Public contracts and token issuance live here.
public class ServiceClientService {

    /** A service token may target only one destination audience. */
    private static final int SINGLE_AUDIENCE = 1;

    /** Wire name of the requested scopes in an error item. */
    private static final String FIELD_SCOPE = "scope";

    /** Wire name of the destination service in an error item. */
    private static final String FIELD_AUDIENCE = "audience";

    /** Wire name of the acting account in an error item. */
    private static final String FIELD_ON_BEHALF_OF = "on_behalf_of";

    /** Maximum length of a value copied to a log or an error message. */
    private static final int LOG_VALUE_MAX_LENGTH = 256;

    /** Per-client grant stored in the allowed-scope list to opt into delegation. */
    public static final String ON_BEHALF_OF_SCOPE = "users.authz.on-behalf-of";

    /** Repository of registered service clients. */
    private final ServiceClientRepository repository;

    /** Constant-time verifier for client secrets. */
    private final UniformCostPasswordVerifier secrets;

    /** Issues signed JWTs for authenticated clients. */
    private final TokenService tokens;

    /** Closed catalogue of scopes that can be issued over HTTP. */
    private final ScopeCatalog scopeCatalog;

    /** Active account lookup for delegated actors. */
    private final UserRepository users;

    /** Registry metadata that allows a service client to assert an organization. */
    @Autowired
    private OrganizationAssertionRegistry organizationAssertions;

    /** Organization rows used to validate the asserted organization. */
    @Autowired
    private OrganizationRepository organizations;

    /**
     * Creates the service with its collaborators.
     *
     * @param clientRepository repository of registered service clients
     * @param secretVerifier constant-time verifier for client secrets
     * @param tokenService issues signed JWTs for authenticated clients
     * @param catalog closed catalogue of issuable scopes
     * @param userRepository active account lookup for delegated actors
     */
    @Autowired
    public ServiceClientService(
            ServiceClientRepository clientRepository,
            UniformCostPasswordVerifier secretVerifier,
            TokenService tokenService,
            ScopeCatalog catalog,
            UserRepository userRepository) {
        this.repository = clientRepository;
        this.secrets = secretVerifier;
        this.tokens = tokenService;
        this.scopeCatalog = catalog;
        this.users = userRepository;
    }

    /**
     * Compatibility constructor for callers that never request actor delegation.
     * @param clientRepository repository of registered service clients
     * @param secretVerifier constant-time verifier for client secrets
     * @param tokenService issues signed JWTs for authenticated clients
     * @param catalog closed catalogue of issuable scopes
     */
    public ServiceClientService(ServiceClientRepository clientRepository,
                                UniformCostPasswordVerifier secretVerifier,
                                TokenService tokenService,
                                ScopeCatalog catalog) {
        this(clientRepository, secretVerifier, tokenService, catalog, null);
    }

    /**
     * Issues a service token; keep uniform-cost check and single audience.
     * @param clientId public client id
     * @param secret client secret
     * @param scope requested scopes
     * @param audience destination service
     * @return signed service JWT
     */
    @Transactional(readOnly = true)
    public String issueServiceToken(String clientId, String secret, String scope, String audience) {
        return issueServiceToken(clientId, secret, scope, audience, null);
    }

    /**
     * Issues a service token, optionally attributed to an active person account.
     *
     * @param clientId public client id
     * @param secret client secret
     * @param scope requested scopes
     * @param audience destination service
     * @param onBehalfOf optional actor account UUID
     * @return signed service JWT
     */
    @Transactional(readOnly = true)
    public String issueServiceToken(String clientId, String secret, String scope, String audience,
                                   String onBehalfOf) {
        return issueServiceToken(clientId, secret, scope, audience, onBehalfOf, null);
    }

    /** Issues a service token with an optional organization claim.
     * @param clientId authenticated client
     * @param secret client secret
     * @param scope requested scopes
     * @param audience destination audience
     * @param onBehalfOf optional active person
     * @param requestedOrganization optional requested organization
     * @return signed service token
     */
    @Transactional(readOnly = true)
    public String issueServiceToken(String clientId, String secret, String scope, String audience,
                                   String onBehalfOf, UUID requestedOrganization) {
        auditRequest(clientId, audience, requestedOrganization, scope, onBehalfOf);
        try {
            String token = issueServiceTokenInternal(clientId, secret, scope, audience, onBehalfOf,
                    requestedOrganization);
            MDC.put("serviceTokenResult", "issued");
            return token;
        } catch (RuntimeException rejected) {
            MDC.put("serviceTokenResult", "rejected");
            throw rejected;
        }
    }

    // Validates client, scopes, audience, actor and organization in one issuance path;
    // splitting it would hide the order in which the rejections are reported.
    @SuppressWarnings("PMD.CognitiveComplexity")
    private String issueServiceTokenInternal(String clientId, String secret, String scope, String audience,
                                             String onBehalfOf, UUID requestedOrganization) {
        // Same reasoning as the person login: an Optional.filter(...) here only
        // reaches the BCrypt when the clientId exists, and the ~100 ms gap
        // enumerates the registered clients even though the answer is the same
        // invalid-credentials either way. See UniformCostPasswordVerifier.
        var client = repository.findByClientIdAndDeletedAtIsNull(clientId).orElse(null);
        if (!secrets.matches(secret, client == null ? null : client.getSecretHash())) {
            throw ApiException.invalidCredentials();
        }

        Set<String> requestedScopes = Arrays.stream(scope == null ? new String[0] : scope.split("[ ,]+"))
                .filter(candidate -> !candidate.isBlank())
                .collect(Collectors.toSet());
        if (requestedScopes.isEmpty()) {
            throw ApiException.required("Missing 'scope'.", FIELD_SCOPE);
        }

        if (audience == null || audience.isBlank()) {
            throw ApiException.required(
                    "Missing 'audience'. It must identify the destination service; there is no default.",
                    FIELD_AUDIENCE);
        }

        for (String requestedScope : requestedScopes) {
            validateRequestedScope(client.getAllowedScopes(), requestedScope);
        }

        Set<String> destinations = requestedScopes.stream()
                .map(scopeCatalog::audienceFor)
                .collect(Collectors.toSet());
        if (destinations.size() > SINGLE_AUDIENCE) {
            throw ApiException.invalidValue(
                    "Requested scopes target more than one service " + destinations
                            + ". Request one token for each audience.", FIELD_SCOPE);
        }

        String derivedAudience = destinations.iterator().next();
        if (!derivedAudience.equals(audience)) {
            throw ApiException.invalidValue(
                    "Declared audience '" + ApiException.reflected(audience)
                            + "' does not match scope destination '"
                            + derivedAudience + "'.", FIELD_AUDIENCE, List.of(derivedAudience));
        }

        User actor = resolveActiveActor(client, onBehalfOf);
        UUID actorId = actor == null ? null : actor.getId();
        UUID effectiveOrganization = requestedOrganization != null ? requestedOrganization
                : actor == null ? null : actor.getOrganizationId();
        if (requestedOrganization != null && actor != null
                && !requestedOrganization.equals(actor.getOrganizationId())) {
            throw invalidOrganizationContext();
        }
        if (effectiveOrganization != null
                && (organizationAssertions == null
                || !organizationAssertions.permits(clientId, audience, requestedScopes)
                || organizations == null
                || organizations.findById(effectiveOrganization)
                    .filter(organization -> organization.getStatus() == Organization.Status.ACTIVE).isEmpty())) {
            throw invalidOrganizationContext();
        }
        MDC.put("serviceTokenOrganizationId", effectiveOrganization == null ? "" : effectiveOrganization.toString());
        TokenClaims.Builder claims = TokenClaims.forService(clientId, audience, requestedScopes);
        if (actorId != null) {
            claims.withOnBehalfOf(actorId);
        }
        claims.withOrganizationId(effectiveOrganization);
        return tokens.signServiceToken(claims.build());
    }

    private User resolveActiveActor(ServiceClient client, String requestedActor) {
        if (requestedActor == null) {
            return null;
        }
        if (!client.getAllowedScopes().contains(ON_BEHALF_OF_SCOPE)) {
            throw ApiException.invalidValue("This client is not enabled to delegate an actor.",
                    FIELD_ON_BEHALF_OF);
        }

        UUID actorId;
        String normalized = requestedActor.trim();
        try {
            actorId = UUID.fromString(normalized);
        } catch (IllegalArgumentException exception) {
            ApiException error = invalidActor();
            error.initCause(exception);
            throw error;
        }
        if (!actorId.toString().equalsIgnoreCase(normalized)) {
            throw invalidActor();
        }

        return users.findByIdAndDeletedAtIsNull(actorId)
                .filter(account -> account.getAccountStatus() == AccountStatus.ACTIVE)
                .orElseThrow(ServiceClientService::invalidActor);
    }

    private static ApiException invalidOrganizationContext() {
        return ApiException.invalidValue("The requested organization context is not allowed.", "organization_id");
    }

    private static void auditRequest(String clientId, String audience, UUID organizationId, String scope,
                                     String onBehalfOf) {
        MDC.put("serviceTokenClientId", safeLog(clientId));
        MDC.put("serviceTokenAudience", safeLog(audience));
        MDC.put("serviceTokenOrganizationId", organizationId == null ? "" : organizationId.toString());
        MDC.put("serviceTokenScopes", safeLog(scope));
        MDC.put("serviceTokenResult", "rejected");
        MDC.put("serviceTokenOnBehalfOf", safeLog(onBehalfOf));
    }

    private static String safeLog(String value) {
        if (value == null) {
            return "";
        }
        String safe = value.replaceAll("[^A-Za-z0-9._,: -]", "_");
        return safe.substring(0, Math.min(LOG_VALUE_MAX_LENGTH, safe.length()));
    }

    private static ApiException invalidActor() {
        return ApiException.invalidValue("on_behalf_of must identify an active account.",
                FIELD_ON_BEHALF_OF);
    }

    private void validateRequestedScope(Set<String> allowedScopes, String requestedScope) {
        if (AssessmentTokenService.ASSESSMENT_SCOPES.contains(requestedScope)
                || !allowedScopes.contains(requestedScope)) {
            throw ApiException.invalidValue(
                    "Scope '" + ApiException.reflected(requestedScope) + "' is not allowed for this client.", FIELD_SCOPE);
        }
        if (!scopeCatalog.isIssuable(requestedScope)) {
            throw ApiException.invalidValue(
                    "Scope '" + ApiException.reflected(requestedScope)
                            + "' cannot be issued with client_credentials. Issuable scopes: "
                            + scopeCatalog.issuableScopes(), FIELD_SCOPE, scopeCatalog.issuableScopes());
        }
    }
}
