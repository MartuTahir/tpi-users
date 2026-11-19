package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import java.util.UUID;

/**
 * Immutable publication snapshot of a committed, persisted lease.
 *
 * @param outboxId persisted row identifier
 * @param eventId stable domain event identifier
 * @param topic unchanged destination topic
 * @param messageKey unchanged partition key
 * @param payload unchanged serialized envelope
 * @param traceparent trace context persisted with the outbox row
 * @param requestId request identifier persisted with the outbox row
 * @param leaseToken persisted ownership token
 */
@SuppressWarnings("PMD.CommentSize")
public record OutboxClaim(UUID outboxId, UUID eventId, String topic,
                          String messageKey, String payload, String traceparent,
                          String requestId, UUID leaseToken) {

    /**
     * Preserves the constructor for snapshots without stored correlation data.
     *
     * @param outboxIdValue persisted row identifier
     * @param eventIdValue stable event identifier
     * @param topicValue destination topic
     * @param messageKeyValue Kafka partition key
     * @param payloadValue serialized envelope
     * @param leaseTokenValue current claim token
     */
    public OutboxClaim(UUID outboxIdValue, UUID eventIdValue, String topicValue, String messageKeyValue,
                       String payloadValue, UUID leaseTokenValue) {
        this(outboxIdValue, eventIdValue, topicValue, messageKeyValue, payloadValue,
                null, null, leaseTokenValue);
    }
}
