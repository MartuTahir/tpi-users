package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Provides persistence and locked batch retrieval for transactional outbox events.
 */
public interface OutboxRepository extends JpaRepository<OutboxEvent, UUID> {

    /**
     * Claims the oldest due row of each key (ties on created_at broken by outbox_id).
     *
     * @param status status of the events to claim
     * @param now instant used to decide which rows are due
     * @param limit maximum number of events to claim
     * @return the claimed events ordered from oldest to newest
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@jakarta.persistence.QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("""
            select e from OutboxEvent e
            where e.status = :status
              and (e.nextAttemptAt is null or e.nextAttemptAt <= :now)
              and not exists (
                select 1 from OutboxEvent older
                where older.messageKey = e.messageKey
                  and older.status = :status
                  and (older.createdAt < e.createdAt
                    or (older.createdAt = e.createdAt and older.outboxId < e.outboxId)))
            order by e.createdAt asc, e.outboxId asc
            """)
    List<OutboxEvent> takeByStatus(OutboxStatus status, Instant now, Limit limit);
}
