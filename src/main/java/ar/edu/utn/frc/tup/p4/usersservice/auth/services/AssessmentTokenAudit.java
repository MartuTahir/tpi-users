package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

/**
 * Audit evidence that a service revoked the assessment tokens of an attempt, written
 * to the outbox in the caller's transaction. It names the service client and the
 * attempt; the token itself never goes in. Issuing tokens is routine and is not
 * recorded here.
 */
@Component
@SuppressWarnings("PMD.CommentSize")
public class AssessmentTokenAudit {

    /** Aggregate type the event is filed under. */
    private static final String AGGREGATE = "assessment-attempt";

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
    public AssessmentTokenAudit(AccountEventPublisher eventPublisher, KafkaTopicsProperties kafkaTopics) {
        this.events = eventPublisher;
        this.topics = kafkaTopics;
    }

    /**
     * A service client revoked the tokens of an attempt. A repeated revocation of the
     * same attempt writes another event: the request is idempotent, the evidence is not.
     *
     * @param clientId the service client that asked for it
     * @param attemptId the attempt whose tokens were revoked
     * @param organizationId organization the gateway verified for the calling service; an attempt is not a
     *                       user row, so its scope cannot be read from the aggregate
     * @param at when it was revoked
     */
    public void revoked(String clientId, UUID attemptId, UUID organizationId, Instant at) {
        events.publish(topics.identityAuditEvents(), attemptId.toString(), "ASSESSMENT_TOKEN_REVOKED", 1,
                new AccountEventPublisher.EventSource(AGGREGATE, attemptId, organizationId),
                new Revoked(clientId, attemptId.toString(), at));
    }

    private record Revoked(String clientId, String attemptId, Instant occurredAt) {
    }
}
