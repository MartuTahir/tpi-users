package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Idempotent insert of an inbound event id. */
public interface ProcessedEventRepositoryCustom {

    /**
     * Stores the event id in the caller's transaction.
     * A duplicate returns {@code false}. Any other database failure aborts it.
     * @param eventId id of the inbound event
     * @param eventType type recorded for observability
     * @return {@code true} when this call inserted the id
     */
    @Transactional(propagation = Propagation.MANDATORY)
    boolean claim(String eventId, String eventType);
}
