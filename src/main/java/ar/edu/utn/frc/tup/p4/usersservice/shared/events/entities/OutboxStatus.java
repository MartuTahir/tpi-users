package ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities;

/**
 * Delivery state of an event stored in the transactional outbox.
 */
public enum OutboxStatus {
    /** Waiting for the outbox poller to publish the event. */
    PENDING,
    /** Successfully published to the broker. */
    PUBLISHED,
    /** Exhausted its publication attempts without succeeding. */
    FAILED
}
