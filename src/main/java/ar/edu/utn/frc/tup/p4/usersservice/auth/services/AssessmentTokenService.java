package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.ServiceClient;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.ServiceClientRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.AssessmentRevocationStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.tokens.TokenClaims;
import ar.edu.utn.frc.tup.p4.usersservice.config.JwtProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.ScopeCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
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
    public static final Set<String> ASSESSMENT_SCOPES = Set.of(
            "assessment.ingest", "assessment.git", "assessment.ai", "assessment.submit");
    /** Wire name of the requested scopes in an error item. */
    private static final String FIELD_SCOPES = "scopes";
    /** Wire name of the destination service in an error item. */
    private static final String FIELD_AUDIENCE = "audience";
    /** Wire name of the expiry instant in an error item. */
    private static final String FIELD_EXPIRES_AT = "expires_at";

    /** Registered service clients. */
    private final ServiceClientRepository repository;
    /** RS256 token issuer. */
    private final TokenService tokens;
    /** Configured scope-to-audience catalogue. */
    private final ScopeCatalog catalog;
    /** JWT issuer and assessment lifetime configuration. */
    private final JwtProperties jwt;
    /** Per-attempt liveness markers read by the gateway. */
    private final AssessmentRevocationStore revocations;
    /** Clock used for validation and the signed issue time. */
    private final Clock clock;
    /** Audit evidence of revoked attempts. */
    private final AssessmentTokenAudit audit;

    /**
     * Creates the assessment issuer.
     *
     * @param clientRepository registered service clients
     * @param tokenService RS256 token issuer
     * @param scopeCatalog approved scopes and audiences
     * @param properties issuer and lifetime configuration
     * @param assessmentRevocations Redis store for attempt liveness
     * @param systemClock UTC clock
     * @param tokenAudit audit evidence of revoked attempts
     */
    public AssessmentTokenService(ServiceClientRepository clientRepository, TokenService tokenService,
                                  ScopeCatalog scopeCatalog, JwtProperties properties,
                                  AssessmentRevocationStore assessmentRevocations,
                                  @Qualifier("auditClock") Clock systemClock,
                                  AssessmentTokenAudit tokenAudit) {
        this.repository = clientRepository;
        this.tokens = tokenService;
        this.catalog = scopeCatalog;
        this.jwt = properties;
        this.revocations = assessmentRevocations;
        this.clock = systemClock;
        this.audit = tokenAudit;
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
    @SuppressWarnings("PMD.PreserveStackTrace")
    public IssuedAssessmentToken issue(String clientId, UUID studentId, UUID attemptId,
                                       Instant expiresAt, String audience, Set<String> requestedScopes) {
        ServiceClient client = requireAssessmentGrant(clientId);
        if (studentId == null || attemptId == null || expiresAt == null
                || audience == null || audience.isBlank() || requestedScopes == null
                || requestedScopes.isEmpty()) {
            throw missingFields(studentId, attemptId, expiresAt, audience, requestedScopes);
        }
        if (requestedScopes.stream().anyMatch(scope -> !ASSESSMENT_SCOPES.contains(scope))) {
            throw ApiException.invalidValue("One or more requested scopes are not assessment scopes.",
                    FIELD_SCOPES, ASSESSMENT_SCOPES);
        }
        for (String scope : requestedScopes) {
            if (!client.getAllowedScopes().contains(scope)) {
                throw ApiException.invalidValue("A requested scope is not allowed for this client.", FIELD_SCOPES);
            }
            if (!catalog.isIssuable(scope)) {
                throw ApiException.invalidValue("A requested scope is not configured for issuance.", FIELD_SCOPES);
            }
        }
        Set<String> audiences = requestedScopes.stream().map(catalog::audienceFor).collect(Collectors.toSet());
        if (audiences.size() != 1 || !audiences.contains(audience)) {
            throw ApiException.invalidValue("All requested scopes must resolve to the requested audience.",
                    FIELD_AUDIENCE, audiences);
        }
        Instant now = clock.instant();
        if (expiresAt.getNano() != 0 || !expiresAt.isAfter(now)
                || Duration.between(now, expiresAt).compareTo(jwt.assessmentMaxTtl()) > 0) {
            throw ApiException.invalidValue(
                    "expiresAt must be a whole-second instant within the allowed lifetime.", FIELD_EXPIRES_AT);
        }
        long ttlSeconds = Duration.between(now, expiresAt).getSeconds();
        if (ttlSeconds <= 0) {
            throw ApiException.invalidValue(
                    "expiresAt must be at least one whole second in the future.", FIELD_EXPIRES_AT);
        }
        try {
            revocations.authorize(attemptId, expiresAt.getEpochSecond(), ttlSeconds);
        } catch (RuntimeException exception) {
            throw ApiException.storageUnavailable();
        }
        TokenClaims claims = TokenClaims.forAssessment(studentId, attemptId, audience,
                requestedScopes, now, expiresAt).build();
        String token = tokens.signAssessmentToken(claims);
        return new IssuedAssessmentToken(token, expiresAt, claims.jti());
    }

    // One errors[] item per missing field, in the order of the request body.
    private static ApiException missingFields(UUID studentId, UUID attemptId, Instant expiresAt,
                                              String audience, Set<String> requestedScopes) {
        Map<String, Boolean> present = new LinkedHashMap<>();
        present.put("student_id", studentId != null);
        present.put("attempt_id", attemptId != null);
        present.put(FIELD_EXPIRES_AT, expiresAt != null);
        present.put(FIELD_AUDIENCE, audience != null && !audience.isBlank());
        present.put(FIELD_SCOPES, requestedScopes != null && !requestedScopes.isEmpty());
        ApiException failure = ApiException.validation("Assessment token fields are required.");
        present.forEach((field, given) -> {
            if (!given) {
                failure.withError(field, UsersErrorCode.VALIDATION_REQUIRED, Map.of());
            }
        });
        return failure;
    }

    /**
     * Revokes an attempt's assessment tokens after checking the persisted grant.
     *
     * @param clientId authenticated service identity
     * @param attemptId attempt identifier
     * @param organizationId organization of the calling service, as verified by the gateway; required
     *                       so the audit event is scoped, with no default organization
     */
    @SuppressWarnings("PMD.PreserveStackTrace")
    @Transactional
    public void revoke(String clientId, UUID attemptId, UUID organizationId) {
        requireAssessmentGrant(clientId);
        if (organizationId == null) {
            throw ApiException.organizationRequired();
        }
        // The marker goes first: deleting it is idempotent and Redis cannot be rolled back, so a
        // failing audit write must never be able to leave the attempt alive. When the delete
        // fails nothing is audited. When the audit fails the request errors, the outbox row
        // rolls back and a retry revokes again (a no-op) and writes the evidence.
        try {
            revocations.revoke(attemptId);
        } catch (RuntimeException exception) {
            throw ApiException.storageUnavailable();
        }
        audit.revoked(clientId, attemptId, organizationId, clock.instant());
    }

    private ServiceClient requireAssessmentGrant(String clientId) {
        ServiceClient client = repository.findByClientIdAndDeletedAtIsNull(clientId).orElse(null);
        if (client == null || !client.getAllowedTokenTypes().contains(ASSESSMENT_TYPE)) {
            throw ApiException.accessDenied();
        }
        return client;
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
