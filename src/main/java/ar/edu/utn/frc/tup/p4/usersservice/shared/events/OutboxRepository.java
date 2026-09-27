package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Provides persistence and locked batch retrieval for transactional outbox events.
 */
public interface OutboxRepository extends JpaRepository<OutboxEvent, UUID> {

    /**
     * Claims a DEC-45b batch using SKIP LOCKED so concurrent pollers select
     * different rows instead of publishing duplicates.
     *
     * @param status status of the events to claim
     * @param limit maximum number of events to claim
     * @return the claimed events ordered from oldest to newest
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@jakarta.persistence.QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("select e from OutboxEvent e where e.status = :status order by e.createdAt asc")
    List<OutboxEvent> takeByStatus(OutboxStatus status, Limit limit);

    /**
     * Claims the next pending rows, skipping ids already tried in this poll.
     *
     * @param status status of the events to claim
     * @param excludedIds outbox ids to skip; must not be empty
     * @param limit maximum number of events to claim
     * @return the claimed events ordered from oldest to newest
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@jakarta.persistence.QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("""
            select e from OutboxEvent e
            where e.status = :status and e.outboxId not in :excludedIds
            order by e.createdAt asc
            """)
    List<OutboxEvent> takeByStatusExcluding(OutboxStatus status, Collection<UUID> excludedIds, Limit limit);
}
