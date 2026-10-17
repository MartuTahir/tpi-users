package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.ServiceClientRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.tokens.TokenClaims;
import ar.edu.utn.frc.tup.p4.usersservice.config.ScopeCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.UniformCostPasswordVerifier;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** Authenticates service clients and validates token scope and audience. */
@Service
public class ServiceClientService {

    /** A service token may target only one destination audience. */
    private static final int SINGLE_AUDIENCE = 1;

    /** Wire name of the requested scopes in an error item. */
    private static final String FIELD_SCOPE = "scope";

    /** Wire name of the destination service in an error item. */
    private static final String FIELD_AUDIENCE = "audience";

    /** Repository of registered service clients. */
    private final ServiceClientRepository repository;

    /** Constant-time verifier for client secrets. */
    private final UniformCostPasswordVerifier secrets;

    /** Issues signed JWTs for authenticated clients. */
    private final TokenService tokens;

    /** Closed catalogue of scopes that can be issued over HTTP. */
    private final ScopeCatalog scopeCatalog;

    /**
     * Creates the service with its collaborators.
     *
     * @param clientRepository repository of registered service clients
     * @param secretVerifier constant-time verifier for client secrets
     * @param tokenService issues signed JWTs for authenticated clients
     * @param catalog closed catalogue of issuable scopes
     */
    public ServiceClientService(
            ServiceClientRepository clientRepository,
            UniformCostPasswordVerifier secretVerifier,
            TokenService tokenService,
            ScopeCatalog catalog) {
        this.repository = clientRepository;
        this.secrets = secretVerifier;
        this.tokens = tokenService;
        this.scopeCatalog = catalog;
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

        return tokens.signServiceToken(
                TokenClaims.forService(clientId, audience, requestedScopes).build());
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
