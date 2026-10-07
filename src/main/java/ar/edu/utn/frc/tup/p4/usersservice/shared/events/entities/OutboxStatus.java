package ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities;

/**
 * Delivery state of an event stored in the transactional outbox.
 */
public enum OutboxStatus {
    /** Waiting for the outbox poller to publish the event. */
    PENDING,
    /** Durably claimed by a worker until its lease expires. */
    IN_PROGRESS,
    /** Successfully published to the broker. */
    PUBLISHED,
    /** Legacy failure state, eligible for redrive; new delivery code never writes it. */
    FAILED,
    /** Permanently excluded from delivery pending an operator redrive. */
    PARKED
}
