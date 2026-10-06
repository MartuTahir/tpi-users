package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.ServiceClient;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.ServiceClientRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.tokens.TokenClaims;
import ar.edu.utn.frc.tup.p4.usersservice.config.JwtProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.ScopeCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.beans.factory.annotation.Qualifier;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Validates the explicit service grant and issues assessment tokens. */
@Service
@SuppressWarnings("PMD.CommentSize")
public class AssessmentTokenService {

    /** Persisted type grant required for assessment issuance. */
    private static final String ASSESSMENT_TYPE = "assessment";
    /** Closed set of assessment scopes accepted by this issuer. */
    private static final Set<String> ASSESSMENT_SCOPES = Set.of(
            "assessment.ingest", "assessment.git", "assessment.ai", "assessment.submit");

    /** Registered service clients. */
    private final ServiceClientRepository repository;
    /** RS256 token issuer. */
    private final TokenService tokens;
    /** Configured scope-to-audience catalogue. */
    private final ScopeCatalog catalog;
    /** JWT issuer and assessment lifetime configuration. */
    private final JwtProperties jwt;
    /** Clock used for validation and the signed issue time. */
    private final Clock clock;

    /**
     * Creates the assessment issuer.
     *
     * @param clientRepository registered service clients
     * @param tokenService RS256 token issuer
     * @param scopeCatalog approved scopes and audiences
     * @param properties issuer and lifetime configuration
     * @param systemClock UTC clock
     */
    public AssessmentTokenService(ServiceClientRepository clientRepository, TokenService tokenService,
                                  ScopeCatalog scopeCatalog, JwtProperties properties,
                                  @Qualifier("auditClock") Clock systemClock) {
        this.repository = clientRepository;
        this.tokens = tokenService;
        this.catalog = scopeCatalog;
        this.jwt = properties;
        this.clock = systemClock;
    }

    /**
     * Validates requested identity, scope, audience and expiry before signing.
     *
     * @param clientId authenticated service identity
     * @param studentId token subject
     * @param attemptId attempt identifier
     * @param expiresAt requested token expiration
     * @param audience destination service
     * @param requestedScopes requested assessment scopes
     * @return the signed token and its response metadata
     */
    @Transactional(readOnly = true)
    public IssuedAssessmentToken issue(String clientId, UUID studentId, UUID attemptId,
                                       Instant expiresAt, String audience, Set<String> requestedScopes) {
        ServiceClient client = repository.findByClientIdAndDeletedAtIsNull(clientId).orElse(null);
        if (client == null || !client.getAllowedTokenTypes().contains(ASSESSMENT_TYPE)) {
            throw ApiException.accessDenied();
        }
        if (studentId == null || attemptId == null || expiresAt == null
                || audience == null || audience.isBlank() || requestedScopes == null
                || requestedScopes.isEmpty()) {
            throw ApiException.validation("Assessment token fields are required.");
        }
        if (requestedScopes.stream().anyMatch(scope -> !ASSESSMENT_SCOPES.contains(scope))) {
            throw ApiException.validation("One or more requested scopes are not assessment scopes.");
        }
        for (String scope : requestedScopes) {
            if (!client.getAllowedScopes().contains(scope)) {
                throw ApiException.validation("A requested scope is not allowed for this client.");
            }
            if (!catalog.isIssuable(scope)) {
                throw ApiException.validation("A requested scope is not configured for issuance.");
            }
        }
        Set<String> audiences = requestedScopes.stream().map(catalog::audienceFor).collect(Collectors.toSet());
        if (audiences.size() != 1 || !audiences.contains(audience)) {
            throw ApiException.validation("All requested scopes must resolve to the requested audience.");
        }
        Instant now = clock.instant();
        if (expiresAt.getNano() != 0 || !expiresAt.isAfter(now)
                || Duration.between(now, expiresAt).compareTo(jwt.assessmentMaxTtl()) > 0) {
            throw ApiException.validation("expiresAt must be a whole-second instant within the allowed lifetime.");
        }
        TokenClaims claims = TokenClaims.forAssessment(studentId, attemptId, audience,
                requestedScopes, now, expiresAt).build();
        String token = tokens.signAssessmentToken(claims);
        return new IssuedAssessmentToken(token, expiresAt, claims.jti());
    }

    /**
     * Result from signing, including claims needed for an exact response.
     *
     * @param accessToken the compact signed token
     * @param expiresAt the exact signed expiration
     * @param jti the unique token identifier
     */
    public record IssuedAssessmentToken(String accessToken, Instant expiresAt, String jti) { }
}
