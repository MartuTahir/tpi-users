package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.AdminEmergencyCodeRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AdminEmergencyAudit.TransientRejection;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Restricted issuance and login-only consumption of an administrator's emergency factor. */
@Service
@SuppressWarnings("PMD.CommentSize")
public final class AdminEmergencyRecoveryService {

    /** Exact server-clock lifetime. */
    private static final Duration LIFETIME = Duration.ofMinutes(15);
    /** Existing password challenge namespace. */
    private static final String CHALLENGE_KEY = "desafio:";
    /** Isolated credential storage. */
    private final AdminEmergencyCodeRepository codes;
    /** Restricted authority and emergency credential primitives. */
    private final AdminEmergencyCredentials material;
    /** Narrow account boundary. */
    private final CredentialService credentials;
    /** Commits mandatory security evidence independently of session creation. */
    private final AdminEmergencyAudit audit;
    /** Deterministic server clock. */
    private final Clock clock;
    /** Existing atomic challenge operations. */
    private final EphemeralTokenService ephemeral;
    /** Existing login-factor attempt budget. */
    private final TotpThrottle throttle;

    /**
     * Wires the existing security and transaction infrastructure.
     * @param repository isolated emergency persistence
     * @param credentialMaterial existing authority and secure code primitives
     * @param credentialService narrow account boundary
     * @param securityAudit mandatory audit and commit boundary
     * @param serverClock server time
     * @param ephemeralTokens existing challenge store
     * @param loginThrottle existing login-factor throttle
     */
    public AdminEmergencyRecoveryService(AdminEmergencyCodeRepository repository, AdminEmergencyCredentials credentialMaterial,
            CredentialService credentialService, AdminEmergencyAudit securityAudit,
            Clock serverClock, EphemeralTokenService ephemeralTokens, TotpThrottle loginThrottle) {
        this.codes = repository;
        this.material = credentialMaterial;
        this.credentials = credentialService;
        this.audit = securityAudit;
        this.clock = serverClock;
        this.ephemeral = ephemeralTokens;
        this.throttle = loginThrottle;
    }

    /**
     * A once-revealed credential; never log this value or its code accessor.
     * @param reference non-secret recovery reference
     * @param code once-revealed plaintext
     * @param expiresAt exclusive validity boundary
     */
    public record Issued(UUID reference, String code, Instant expiresAt) {
        /** @return a credential-free representation */
        @Override
        public String toString() {
            return "Issued[redacted]";
        }
    }

    /**
     * Issues after the authorized operator independently verifies the identity.
     * @param userId existing administrator
     * @param secret installation recovery secret
     * @return a code revealed only after its issuance audit commits
     */
    public Issued issue(UUID userId, CharSequence secret) {
        Objects.requireNonNull(userId, "userId");
        if (!material.authorized(secret)) {
            reject(userId, "INSTALLATION_SECRET_REJECTED");
            throw new SecurityException("Emergency recovery denied.");
        }
        Issued issued;
        try {
            issued = audit.commit(status -> {
                if (!credentials.lockEmergencyAdministrator(userId)) {
                    return null;
                }
                Instant now = clock.instant();
                UUID reference = UUID.randomUUID();
                String code = material.generate();
                codes.retire(userId, now);
                codes.insert(reference, userId, material.digest(userId, code), now, now.plus(LIFETIME));
                audit.write(userId, "ADMIN_MFA_EMERGENCY_ISSUED", Map.of("recovery_reference", reference,
                        "issued_at", now, "expires_at", now.plus(LIFETIME), "method", "INSTALLATION_OPERATOR_CLI"));
                return new Issued(reference, code, now.plus(LIFETIME));
            });
        } catch (RuntimeException exception) {
            recordFailure(userId, exception);
            throw exception;
        }
        if (issued == null) {
            reject(userId, "INELIGIBLE_ACCOUNT");
            throw new SecurityException("Emergency recovery denied.");
        }
        return issued;
    }

    /**
     * Commits consumption and mandatory evidence before any session is created.
     * An owner that is not an administrator is refused first, without audit or budget.
     * @param challengeId existing password-authenticated challenge
     * @param code supplied emergency factor
     * @return the authenticated owner
     */
    public UUID consume(String challengeId, String code) {
        return consume(challengeId, code, null);
    }

    /** Consumes the emergency factor only in the namespace that issued the password challenge.
     * @param challengeId existing password-authenticated challenge
     * @param code supplied emergency factor
     * @param organizationId organization scope, or null for platform accounts
     * @return the authenticated owner
     */
    public UUID consume(String challengeId, String code, UUID organizationId) {
        UUID userId = challengeOwner(challengeId, organizationId);
        requireAdministrator(userId);
        // A suspended administrator holds a valid password challenge but may not sign in:
        // name the suspension instead of letting the emergency lock below answer
        // invalid-code and record a failure the person never made.
        if (credentials.isSuspended(userId)) {
            throw ApiException.forAccountStatus(AccountStatus.SUSPENDED);
        }
        checkLoginBudget(userId);
        try {
            audit.commit(status -> {
                if (!credentials.lockEmergencyAdministrator(userId)) {
                    throw ApiException.invalidCode();
                }
                Instant now = clock.instant();
                UUID reference = codes.consume(userId, material.digest(userId, code), now).orElseThrow(ApiException::invalidCode);
                if (!ephemeral.consume(challengeKey(challengeId, organizationId))
                        .filter(userId.toString()::equals).isPresent()) {
                    throw ApiException.invalidCode();
                }
                ephemeral.consume(channelKey(challengeId, organizationId));
                var recipients = credentials.emergencyAlertRecipients(userId, organizationId);
                audit.used(userId, reference, now, organizationId, recipients);
                return userId;
            });
        } catch (RuntimeException exception) {
            recordFailure(userId, exception);
            throw exception;
        }
        throttle.clear(userId, TotpThrottle.Bucket.LOGIN);
        return userId;
    }

    /**
     * Resolves the password proof without attributing untrusted input to an account.
     * @param challengeId existing password challenge
     * @param organizationId trusted organization scope, or null for platform accounts
     * @return its owner; absent proof is rejected without durable amplification
     */
    private UUID challengeOwner(String challengeId, UUID organizationId) {
        UUID userId;
        try {
            userId = ephemeral.find(challengeKey(challengeId, organizationId)).map(UUID::fromString).orElse(null);
        } catch (RuntimeException exception) {
            audit.observeRejection(TransientRejection.CHALLENGE_LOOKUP_FAILURE);
            throw exception;
        }
        if (userId == null) {
            audit.observeRejection(TransientRejection.MISSING_PASSWORD_CHALLENGE);
            throw ApiException.invalidCode();
        }
        return userId;
    }

    private static String challengeKey(String challengeId, UUID organizationId) {
        return CHALLENGE_KEY + namespace(organizationId) + ":" + challengeId;
    }

    private static String channelKey(String challengeId, UUID organizationId) {
        return "desafio-canal:" + namespace(organizationId) + ":" + challengeId;
    }

    private static String namespace(UUID organizationId) {
        return organizationId == null ? "platform" : organizationId.toString();
    }

    /**
     * Answers an account that does not hold the ADMIN role like any wrong code, with no rejection
     * event and without spending its login budget; a metric counts it. An administrator whose
     * state changed after the password proof goes on to the durable rejection, as before.
     * @param userId password-authenticated owner
     */
    private void requireAdministrator(UUID userId) {
        if (!credentials.hasAdministratorRole(userId)) {
            audit.observeRejection(TransientRejection.NOT_AN_ADMINISTRATOR);
            throw ApiException.invalidCode();
        }
    }

    /**
     * Refuses blocked requests before any durable recovery work or rejection event.
     * @param userId password-authenticated owner; no anonymous shared lockout
     */
    private void checkLoginBudget(UUID userId) {
        try {
            throttle.check(userId, TotpThrottle.Bucket.LOGIN);
        } catch (RuntimeException exception) {
            audit.observeRejection(TransientRejection.LOGIN_BUDGET_REJECTED);
            throw exception;
        }
    }

    /**
     * Attempts independent rejection evidence while preserving the original failure.
     * @param userId known owner
     * @param exception operation failure
     */
    private void recordFailure(UUID userId, RuntimeException exception) {
        try {
            reject(userId, exception instanceof ApiException ? "LOGIN_FACTOR_REJECTED" : "INFRASTRUCTURE_FAILURE");
        } catch (RuntimeException auditFailure) {
            exception.addSuppressed(auditFailure);
        }
    }

    /**
     * Rejection evidence survives the failed operation without credentials.
     * @param userId attributable recovery account
     * @param reason fixed internal reason
     */
    private void reject(UUID userId, String reason) {
        audit.commit(status -> {
            audit.write(userId, "ADMIN_MFA_EMERGENCY_REJECTED", Map.of("reason", reason, "occurred_at", clock.instant()));
            return userId;
        });
    }
}
