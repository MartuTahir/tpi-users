package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Audit evidence that an existing account was locked out by failed logins. Failed
 * attempts are not recorded one by one: that would write down every address anyone
 * types, registered or not, and an attacker could fill the table. Only the moment an
 * existing account locks is, once per lock, and an address that has no account leaves
 * nothing.
 *
 * <p>The login that is refused rolls its transaction back, so the event is written in
 * a transaction of its own. The audit never changes the answer: if it cannot be
 * written the login still gets its "too many attempts".
 */
@Component
@SuppressWarnings("PMD.CommentSize")
public class LoginLockAudit {

    /** Aggregate type the event is filed under. */
    private static final String AGGREGATE = "user";

    /** Logs a failed write, without the address. */
    private static final Logger LOG = LoggerFactory.getLogger(LoginLockAudit.class);

    /** Value of the marker counter the first time a lock is seen. */
    private static final long FIRST_REFUSAL = 1L;

    /** Prefix of the marker that says a lock was already reported. */
    private static final String REPORTED_PREFIX = "audit:login-locked:";

    /** Finds the account behind an address. */
    private final CredentialService credentials;

    /** Remembers which locks were already reported. */
    private final EphemeralTokenService ephemeral;

    /** Transactional outbox publisher. */
    private final AccountEventPublisher events;

    /** Destination topic catalogue. */
    private final KafkaTopicsProperties topics;

    /** Runs the write in a transaction of its own. */
    private final TransactionTemplate transaction;

    /** Where "now" comes from. */
    private final Clock clock;

    /**
     * Creates the audit writer.
     *
     * @param credentialService finds the account behind an address
     * @param ephemeralTokenService remembers which locks were already reported
     * @param eventPublisher transactional outbox publisher
     * @param kafkaTopics destination topic catalogue
     * @param manager SQL transactions
     * @param systemClock where "now" comes from
     */
    public LoginLockAudit(CredentialService credentialService, EphemeralTokenService ephemeralTokenService,
                          AccountEventPublisher eventPublisher, KafkaTopicsProperties kafkaTopics,
                          PlatformTransactionManager manager, @Qualifier("auditClock") Clock systemClock) {
        this.credentials = credentialService;
        this.ephemeral = ephemeralTokenService;
        this.events = eventPublisher;
        this.topics = kafkaTopics;
        this.clock = systemClock;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * A login attempt was refused because its address is locked. Writes the event for
     * the first refusal of each lock and ignores the rest.
     *
     * @param email the address that is locked, in lowercase
     * @param organizationId organization the login was attempted in, or null for the platform
     * @param remaining how long the lock lasts
     */
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    public void locked(String email, UUID organizationId, Duration remaining) {
        String marker = REPORTED_PREFIX + (organizationId == null ? "platform" : organizationId) + ":" + email;
        try {
            // The marker lives as long as the lock, so each lock is reported once.
            if (ephemeral.increment(marker, remaining) != FIRST_REFUSAL) {
                return;
            }
            var account = credentials.findForPasswordReset(email, organizationId);
            if (account == null) {
                return;
            }
            UUID userId = account.userId();
            transaction.executeWithoutResult(status -> events.publish(
                    topics.identityAuditEvents(), userId.toString(), "LOGIN_LOCKED", 1, AGGREGATE, userId,
                    new Locked(userId.toString(), clock.instant(), remaining.toSeconds())));
        } catch (RuntimeException failure) {
            LOG.warn("LOGIN_LOCKED audit event could not be written: {}", failure.getClass().getSimpleName());
            // The marker was taken before the write: release it, or the rest of this lock
            // would see it as already reported and never audit it.
            release(marker);
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private void release(String marker) {
        try {
            ephemeral.delete(marker);
        } catch (RuntimeException ignored) {
            // Redis is the likely cause of the first failure too: the lock then goes unreported.
        }
    }

    private record Locked(String userId, Instant occurredAt, long lockSeconds) {
    }
}
