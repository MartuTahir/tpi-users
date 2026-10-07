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
 * @param leaseToken persisted ownership token
 */
@SuppressWarnings("PMD.CommentSize")
public record OutboxClaim(UUID outboxId, UUID eventId, String topic,
                          String messageKey, String payload, UUID leaseToken) {
}
