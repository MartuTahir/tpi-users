package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.ServiceClientRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.tokens.TokenClaims;
import ar.edu.utn.frc.tup.p4.usersservice.config.ScopeCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.UniformCostPasswordVerifier;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/** Authenticates service clients and validates token scope and audience. */
@Service
public class ServiceClientService {

    /** A service token may target only one destination audience. */
    private static final int SINGLE_AUDIENCE = 1;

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
            throw ApiException.validation("Missing 'scope'.");
        }

        if (audience == null || audience.isBlank()) {
            throw ApiException.validation(
                    "Missing 'audience'. It must identify the destination service; there is no default.");
        }

        for (String requestedScope : requestedScopes) {
            if (AssessmentTokenService.ASSESSMENT_SCOPES.contains(requestedScope)) {
                throw ApiException.validation(
                        "Scope '" + requestedScope + "' is not allowed for this client.");
            }
            if (!client.getAllowedScopes().contains(requestedScope)) {
                throw ApiException.validation(
                        "Scope '" + requestedScope + "' is not allowed for this client.");
            }
            if (!scopeCatalog.isIssuable(requestedScope)) {
                throw ApiException.validation(
                        "Scope '" + requestedScope + "' cannot be issued with client_credentials. Issuable scopes: "
                                + scopeCatalog.issuableScopes());
            }
        }

        Set<String> destinations = requestedScopes.stream()
                .map(scopeCatalog::audienceFor)
                .collect(Collectors.toSet());
        if (destinations.size() > SINGLE_AUDIENCE) {
            throw ApiException.validation(
                    "Requested scopes target more than one service " + destinations
                            + ". Request one token for each audience.");
        }

        String derivedAudience = destinations.iterator().next();
        if (!derivedAudience.equals(audience)) {
            throw ApiException.validation(
                    "Declared audience '" + audience + "' does not match scope destination '"
                            + derivedAudience + "'.");
        }

        return tokens.signServiceToken(
                TokenClaims.forService(clientId, audience, requestedScopes).build());
    }
}
