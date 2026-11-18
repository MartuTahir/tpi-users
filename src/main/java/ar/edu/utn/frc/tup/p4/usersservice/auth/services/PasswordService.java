package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.AgentTokenRevoker;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.SecondaryResetResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.RateLimitProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.PasswordChangedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.tx.OnRollback;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.PasswordPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Handles password reset and change, including the self-service reset flow.
 */
@Service
// The constructor needs one @param per dependency; that exceeds PMD's
// 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public class PasswordService {

    /** Generic response for {@link #requestReset(String)}, e-mail exists or not. */
    private static final String CONSTANT_RESPONSE = "Si el email existe, te enviamos las instrucciones.";
    /** Source of randomness for reset tokens. */
    private static final SecureRandom RANDOM = new SecureRandom();
    /** Number of random bytes used to build a reset token. */
    private static final int RESET_TOKEN_BYTES = 32;
    /**
 * DEC-16. Deliberately short: an active reset token can be used to
 * take over an account.
 */
    private static final Duration RESET_TTL = Duration.ofMinutes(15);

    /** Reads and updates stored user credentials. */
    private final CredentialService credentials;
    /** Stores single-use, time-limited tokens (reset links, activation links). */
    private final EphemeralTokenService ephemeralTokens;
    /** Session storage, used to close sessions after a password change. */
    private final TokenStore store;
    /** Publishes password-related notification e-mails. */
    private final NotificationEventPublisher mails;
    /** Rate limits for the public reset endpoint. */
    private final RateLimitProperties rate;
    /** Base URL used to build the reset link sent by e-mail. */
    private final String frontendUrl;
    /** Writes domain events to the transactional outbox. */
    private final AccountEventPublisher events;
    /** Kafka topic names. */
    private final KafkaTopicsProperties topics;
    /** Revokes the agent tokens of an account whose password changed. */
    private final AgentTokenRevoker agentTokens;

    /**
 * @param credentialService reads and updates stored user credentials
 * @param ephemeralTokenService stores single-use, time-limited tokens
 * @param tokenStore session storage, used to close sessions after a change
 * @param notificationPublisher publishes password-related e-mails
 * @param rateLimitProperties rate limits for the public reset endpoint
 * @param accountEventPublisher writes domain events to the outbox
 * @param kafkaTopicsProperties Kafka topic names
 * @param frontendUrlValue base URL used to build the reset link
 * @param agentTokenRevoker revokes agent tokens when the password changes
 */
    public PasswordService(CredentialService credentialService, EphemeralTokenService ephemeralTokenService,
                           TokenStore tokenStore, NotificationEventPublisher notificationPublisher,
                           RateLimitProperties rateLimitProperties,
                           AccountEventPublisher accountEventPublisher,
                           KafkaTopicsProperties kafkaTopicsProperties,
                           @Value("${users.front-url:https://app.tpi.utn.frc}") String frontendUrlValue,
                           AgentTokenRevoker agentTokenRevoker) {
        this.credentials = credentialService; this.ephemeralTokens = ephemeralTokenService;
        this.store = tokenStore; this.mails = notificationPublisher;
        this.rate = rateLimitProperties; this.frontendUrl = frontendUrlValue;
        this.events = accountEventPublisher; this.topics = kafkaTopicsProperties;
        this.agentTokens = agentTokenRevoker;
    }

    /**
 * Changes the password of an already authenticated user and closes their
 * existing sessions.
 *
 * @param userId id of the user changing their password
 * @param currentPassword the password currently in use, to prove ownership
 * @param newPassword the password to set
 */
    @Transactional
    public void change(UUID userId, String currentPassword, String newPassword) {
        if (!credentials.verifyPasswordOf(userId, currentPassword)) {
            throw ApiException.invalidCredentials();
        }
        // Checked after the ownership proof, so it tells a stranger nothing about the password.
        if (currentPassword.equals(newPassword)) {
            throw ApiException.passwordSameAsCurrent("The new password must be different from the current one.");
        }
        credentials.updatePassword(userId, newPassword);
        publishPasswordChanged(userId, PasswordChangedPayload.Trigger.USER_CHANGE);
        store.deleteSession(userId);     // Close old sessions.
        agentTokens.revokeAllForUser(userId, AgentTokenRevoker.Reason.PASSWORD_CHANGED);
    }

    /**
 * DEC-16 - half 1: REQUEST. Always returns the same response, e-mail or not.
 *
 * @param email address to send the reset link to, if it belongs to an account
 * @return the same constant message regardless of whether the e-mail exists
 */
    @Transactional
    public String requestReset(String email) {
        return requestReset(email, null);
    }

    /**
     * Requests a reset in one organization namespace while keeping the response constant.
     * @param email the account email address.
     * @param organization the resolved organization context.
     * @return the same acknowledgement for existing and unknown accounts.
 */
    @Transactional
    public String requestReset(String email, CredentialService.OrganizationContext organization) {
        UUID organizationId = organization == null ? null : organization.id();
        String namespace = namespace(organizationId);
        // DEC-33: this does NOT become a 6-digit code. Guessing a reset IS
        // taking an account; activating an email does not grant anyone
        // access. Different impact, different mechanism.
        //
        // Count against the limit BEFORE looking up the account and use the email
        // provided, whether it exists or not. Reversing the order would leak data:
        // only registered addresses would reach the limit. Count attempts rather
        // than failures because there is no successful outcome that can clear the budget.
        //
        // Without this, the public endpoint is unbounded: unlimited email to any
        // address and uncontrolled growth of outbox_events.
        String key = namespace + ":" + email.toLowerCase(Locale.ROOT);
        store.checkRateLimit("reset", key, rate.resetWindow(), rate.resetMaxRequests(), false)
                .ifPresent(remaining -> {
                    throw ApiException.tooManyAttempts(remaining);
                });

        var resetData = credentials.findForPasswordReset(email, organizationId);
        if (resetData != null) {
            // Same structure as the activation link (RegistrationService):
            //   reset:{sha256(token)}   -> userId   (entry point for the link)
            //   reset:email:{email}     -> sha256   (index used to invalidate on resend)
            // Without the index, each request would leave the previous link active,
            // accumulating N valid links at the same time.
            ephemeralTokens.consume(indexKey(namespace, resetData.email()))
                    .ifPresent(previousHash -> ephemeralTokens.consume(resetKey(namespace, previousHash)));

            byte[] bytes = new byte[RESET_TOKEN_BYTES];
            RANDOM.nextBytes(bytes);
            String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            String hash = hash(token);

            ephemeralTokens.save(resetKey(namespace, hash), resetData.userId().toString(), RESET_TTL);
            ephemeralTokens.save(indexKey(namespace, resetData.email()), hash, RESET_TTL);
            mails.send(EmailType.RESET_PASSWORD, resetData.userId(), resetData.email(), Map.of(
                    "firstNames", resetData.firstNames(),
                    "enlace", resetUrl(organization, token)));
        }
        return CONSTANT_RESPONSE;
    }

    /**
 * Sends the reset link only to a verified backup address. The response is
 * the same when the account does not exist and when it has no verified backup.
 *
 * @param email the institutional address
 * @return the same public acknowledgement regardless of account state
 */
    @Transactional
    public SecondaryResetResponse requestSecondaryReset(String email) {
        return requestSecondaryReset(email, null);
    }

    /**
     * Sends a reset link to the verified secondary address inside one namespace.
     * @param email the account email address.
     * @param organization the resolved organization context.
     * @return the same acknowledgement for existing and unknown accounts.
 */
    @Transactional
    public SecondaryResetResponse requestSecondaryReset(String email, CredentialService.OrganizationContext organization) {
        UUID organizationId = organization == null ? null : organization.id();
        String namespace = namespace(organizationId);
        String key = namespace + ":" + email.toLowerCase(Locale.ROOT);
        store.checkRateLimit("reset", key, rate.resetWindow(), rate.resetMaxRequests(), false)
                .ifPresent(remaining -> {
                    throw ApiException.tooManyAttempts(remaining);
                });
        var resetData = credentials.findForPasswordReset(email, organizationId);
        if (resetData == null) {
            return SecondaryResetResponse.acknowledged();
        }
        var backup = credentials.backupMailbox(resetData.userId());
        if (backup.email() == null || !backup.verified()) {
            return SecondaryResetResponse.acknowledged();
        }
        ephemeralTokens.consume(indexKey(namespace, resetData.email()))
                .ifPresent(previousHash -> ephemeralTokens.consume(resetKey(namespace, previousHash)));
        byte[] bytes = new byte[RESET_TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String digest = hash(token);
        ephemeralTokens.save(resetKey(namespace, digest), resetData.userId().toString(), RESET_TTL);
        ephemeralTokens.save(indexKey(namespace, resetData.email()), digest, RESET_TTL);
        mails.send(EmailType.RESET_PASSWORD, resetData.userId(), backup.email(), Map.of(
                "firstNames", resetData.firstNames(),
                "enlace", resetUrl(organization, token)));
        return SecondaryResetResponse.acknowledged();
    }

    /**
 * DEC-16 - half 2: CONFIRM. Its own path, its own body.
 *
 * @param token the reset token received in the link
 * @param newPassword the password to set once the token is validated
 */
    @Transactional
    public void confirmReset(String token, String newPassword) {
        confirmReset(token, newPassword, null);
    }

    /**
 * Confirms a reset token only in the namespace that issued the link.
 * @param newPassword the replacement password.
 * @param organization the resolved organization context.
 * @param token the token presented by the caller.
 */
    @Transactional
    public void confirmReset(String token, String newPassword, CredentialService.OrganizationContext organization) {
        UUID organizationId = organization == null ? null : organization.id();
        String namespace = namespace(organizationId);
        // Validate the policy BEFORE consuming the token. consume() deletes the
        // Redis key, and Redis is outside the @Transactional rollback: with the
        // previous order, entering a password that failed the policy returned 400
        // AND invalidated the link. A typing mistake forced another email request.
        PasswordPolicy.validate(newPassword);

        // 1. Mutex: atomic consume, exactly as before.
        UUID userId = ephemeralTokens.consume(resetKey(namespace, hash(token)))   // Single-use and atomic.
                .map(UUID::fromString)
                .orElseThrow(ApiException::invalidCode);

        // 2. Compensation (DEC-47): if the transaction rolls back, the reset
        //    link becomes available again. Same criterion as activate():
        //    re-save with the full RESET_TTL (15 min).
        OnRollback.run(() ->
                ephemeralTokens.save(resetKey(namespace, hash(token)), userId.toString(), RESET_TTL));

        credentials.updatePassword(userId, newPassword);
        publishPasswordChanged(userId, PasswordChangedPayload.Trigger.PASSWORD_RESET);
        store.deleteSession(userId);   // Stays in-transaction as before: evicting a session
                                       // when the password did not persist is safe direction.
        agentTokens.revokeAllForUser(userId, AgentTokenRevoker.Reason.PASSWORD_CHANGED);
    }

    // Written in the same transaction as the new hash: a change that rolls
    // back leaves no event, so Notifications never confirms a change that
    // did not happen.
    private void publishPasswordChanged(UUID userId, PasswordChangedPayload.Trigger trigger) {
        PasswordChangedPayload payload =
                new PasswordChangedPayload(userId.toString(), Instant.now().toString(), trigger.name());
        events.publish(topics.usersEvents(), userId.toString(), "PASSWORD_CHANGED", 1, "user", userId, payload);
        // The same fact for the audit trail: the event above is for the services that react to it.
        events.publish(topics.identityAuditEvents(), userId.toString(), "PASSWORD_CHANGED", 1, "user", userId,
                payload);

        var backup = credentials.backupMailbox(userId);
        if (backup.accountEmail() != null) {
            mails.send(EmailType.SECURITY_PASSWORD_CHANGED, userId, backup.accountEmail(), Map.of(
                    "firstNames", backup.firstNames() == null ? "" : backup.firstNames()
            ));
        }
    }

    private String resetKey(String namespace, String hash) {
        return "reset:" + namespace + ":" + hash;
    }

    private String indexKey(String namespace, String email) {
        return "reset:email:" + namespace + ":" + email;
    }

    private String namespace(UUID organizationId) {
        return organizationId == null ? "platform" : organizationId.toString();
    }

    private String resetUrl(CredentialService.OrganizationContext organization, String token) {
        String entryPath = organization == null ? "/platform" : "/o/" + organization.slug();
        return frontendUrl + entryPath + "/reset?token=" + token;
    }

    /**
 * The token is stored HASHED: access to Redis must not enable account takeover.
 *
 * @param token the raw reset token
 * @return the hashed, URL-safe representation of {@code token}
 */
    private String hash(String token) {
        // A dump, replica, backup, or MONITOR command would otherwise expose
        // a working reset link for every active request.
        //
        // Plain SHA-256 is sufficient for the same reason as in
        // RegistrationService: the token already contains 256 random bits,
        // so there is no dictionary to attack and no need to incur BCrypt's
        // cost on the hot path.
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
