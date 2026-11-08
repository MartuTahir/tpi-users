package ar.edu.utn.frc.tup.p4.usersservice.privacy.security;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.AuthPersonalDataPort;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Double confirmation of every ARCO action: the password and a fresh,
 * single-use second-factor code, in the order of {@code UserService.deactivate}
 * (rules, password, second factor). A trusted device never replaces it: the
 * code is always verified, never inferred from the session.
 *
 * <p>Irreversible actions also need the person to type the scope (request
 * number, name). Sensitive reads need a privacy elevation: the same
 * confirmation, valid for a few minutes and tied to the session. Failed
 * attempts are audited in their own transaction and counted against the
 * existing lock.</p>
 */
// Javadoc keeps one line per @param.
@SuppressWarnings({"PMD.CommentSize", "PMD.FieldDeclarationsShouldBeAtStartOfClass"})
@Service
public class PrivacyStrongConfirmation {

    /** Bucket of the lock that counts confirmation attempts. */
    private static final String BUCKET = "privacy-confirmation";

    /** Window of the attempt lock. */
    private static final Duration WINDOW = Duration.ofMinutes(15);

    /** Attempts allowed within the window. */
    private static final int MAX_ATTEMPTS = 10;

    /**
     * What the caller sends to confirm.
     *
     * @param password        the current password
     * @param twoFactorCode   a fresh second-factor code
     * @param typedScope      the typed scope, for irreversible actions
     */
    public record Confirmation(String password, String twoFactorCode, String typedScope) { }

    /** Password check. */
    private final CredentialService credentials;

    /** Second factor and attempt lock. */
    private final EphemeralTokenService ephemeral;

    /** Second-factor enrolment state. */
    private final AuthPersonalDataPort authPort;

    /** Audit of refused attempts. */
    private final PrivacyAuditService audit;

    /** JDBC access for elevations. */
    private final JdbcTemplate jdbc;

    /** Clock. */
    private final Clock clock;

    /** Minutes an elevation lasts. */
    private final long elevationMinutes;

    /**
     * @param credentialService password check
     * @param tokens            second factor and lock
     * @param authDoor          second-factor enrolment
     * @param auditService      audit of refused attempts
     * @param jdbcTemplate      JDBC access
     * @param timeSource        clock
     * @param minutes           minutes an elevation lasts
     */
    public PrivacyStrongConfirmation(CredentialService credentialService,
                                     EphemeralTokenService tokens, AuthPersonalDataPort authDoor,
                                     PrivacyAuditService auditService, JdbcTemplate jdbcTemplate,
                                     Clock timeSource,
                                     @Value("${users.privacy.elevation-minutes:10}") long minutes) {
        this.credentials = credentialService;
        this.ephemeral = tokens;
        this.authPort = authDoor;
        this.audit = auditService;
        this.jdbc = jdbcTemplate;
        this.clock = timeSource;
        this.elevationMinutes = minutes;
    }

    /**
     * Requires password and second factor; for irreversible actions also the
     * typed scope.
     *
     * @param actorId       who acts
     * @param scopeKey      organization id or PLATFORM, for the audit of a failure
     * @param confirmation  what the caller sent
     * @param expectedScope the text that must be typed, or null when not irreversible
     */
    public void require(UUID actorId, String scopeKey, Confirmation confirmation,
                        String expectedScope) {
        if (confirmation == null || blank(confirmation.password())
                || blank(confirmation.twoFactorCode())) {
            throw ApiException.privacy(UsersErrorCode.USERS_PRIVACY_CONFIRMATION_REQUIRED,
                    "Confirmation required",
                    "This action needs your password and a fresh second-factor code.", Map.of());
        }
        if (expectedScope != null && (confirmation.typedScope() == null
                || !expectedScope.equalsIgnoreCase(confirmation.typedScope().trim()))) {
            throw ApiException.privacy(UsersErrorCode.USERS_PRIVACY_SCOPE_MISMATCH,
                    "Scope mismatch", "The typed scope does not match.", Map.of());
        }
        Optional<Duration> locked = ephemeral.checkRateLimit(BUCKET, actorId.toString(),
                WINDOW, MAX_ATTEMPTS);
        if (locked.isPresent()) {
            audit.denied(scopeKey, "CONFIRMATION_LOCKED", actorId, null);
            throw ApiException.tooManyAttempts(locked.get());
        }
        if (!credentials.verifyPasswordOf(actorId, confirmation.password())) {
            audit.denied(scopeKey, "CONFIRMATION_BAD_PASSWORD", actorId, null);
            throw ApiException.invalidCredentials();
        }
        try {
            ephemeral.verifySecondFactor(actorId, confirmation.twoFactorCode());
        } catch (ApiException e) {
            audit.denied(scopeKey, "CONFIRMATION_BAD_SECOND_FACTOR", actorId, null);
            throw e;
        }
    }

    /**
     * Resolvers and executors must have an authenticator app: the e-mail
     * code is not enough for them.
     *
     * @param actorId the resolver
     */
    public void requireResolverTotp(UUID actorId) {
        if (!authPort.isTotpActive(actorId)) {
            throw ApiException.privacy(UsersErrorCode.USERS_PRIVACY_TOTP_REQUIRED,
                    "TOTP required",
                    "Enable the authenticator app before resolving data requests.", Map.of());
        }
    }

    /**
     * Opens a privacy elevation for the session after a full confirmation.
     *
     * @param actorId      who elevates
     * @param sessionId    the session it is tied to
     * @param scopeKey     organization id or PLATFORM
     * @param confirmation password and second factor
     * @return when the elevation expires
     */
    @Transactional
    public java.time.Instant elevate(UUID actorId, String sessionId, String scopeKey,
                                     Confirmation confirmation) {
        require(actorId, scopeKey, confirmation, null);
        java.time.Instant expires = clock.instant().plus(Duration.ofMinutes(elevationMinutes));
        jdbc.update("INSERT INTO privacy_elevations (user_id, session_id, expires_at) "
                + "VALUES (?, ?, ?) ON DUPLICATE KEY UPDATE expires_at = VALUES(expires_at)",
                actorId.toString(), session(sessionId), LocalDateTime.ofInstant(expires, ZoneOffset.UTC));
        return expires;
    }

    /**
     * @param actorId   who reads
     * @param sessionId the session
     * @return whether an elevation is active for that session
     */
    public boolean isElevated(UUID actorId, String sessionId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM privacy_elevations "
                + "WHERE user_id = ? AND session_id = ? AND expires_at > ?", Integer.class,
                actorId.toString(), session(sessionId),
                LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
        return count != null && count > 0;
    }

    /**
     * @param actorId   who reads
     * @param sessionId the session
     */
    public void requireElevation(UUID actorId, String sessionId) {
        if (!isElevated(actorId, sessionId)) {
            throw ApiException.privacy(UsersErrorCode.USERS_PRIVACY_ELEVATION_REQUIRED,
                    "Elevation required",
                    "Confirm with your password and a second-factor code to read this.", Map.of());
        }
    }

    private static String session(String sessionId) {
        return sessionId == null ? "none" : sessionId;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
