package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

/**
 * Credential-free audit evidence of the TOTP second factor, written to the outbox in
 * the caller's transaction. A secret, a code or a recovery code never goes in: the
 * events only say that a user turned the second factor on or off, or replaced the
 * recovery codes, and when. Nobody is told by mail.
 */
@Component
@SuppressWarnings("PMD.CommentSize")
public class TotpAudit {

    /** Aggregate type the events are filed under. */
    private static final String AGGREGATE = "user";

    /** Transactional outbox publisher. */
    private final AccountEventPublisher events;

    /** Destination topic catalogue. */
    private final KafkaTopicsProperties topics;

    /**
     * Creates the audit writer.
     *
     * @param eventPublisher transactional outbox publisher
     * @param kafkaTopics destination topic catalogue
     */
    public TotpAudit(AccountEventPublisher eventPublisher, KafkaTopicsProperties kafkaTopics) {
        this.events = eventPublisher;
        this.topics = kafkaTopics;
    }

    /**
     * The user proved the pending secret and the second factor is now on.
     *
     * @param userId the owner
     * @param at when it was turned on
     */
    public void enabled(UUID userId, Instant at) {
        publish(userId, "TOTP_ENABLED", at);
    }

    /**
     * The user turned the second factor off.
     *
     * @param userId the owner
     * @param at when it was turned off
     */
    public void disabled(UUID userId, Instant at) {
        publish(userId, "TOTP_DISABLED", at);
    }

    /**
     * The user replaced the recovery codes with new ones.
     *
     * @param userId the owner
     * @param at when they were replaced
     */
    public void recoveryCodesRegenerated(UUID userId, Instant at) {
        publish(userId, "TOTP_RECOVERY_CODES_REGENERATED", at);
    }

    private void publish(UUID userId, String type, Instant at) {
        events.publish(topics.identityAuditEvents(), userId.toString(), type, 1, AGGREGATE, userId,
                new Occurred(userId.toString(), at));
    }

    private record Occurred(String userId, Instant occurredAt) {
    }
}
