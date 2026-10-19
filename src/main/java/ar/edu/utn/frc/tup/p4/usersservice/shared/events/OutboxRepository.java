package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Provides persistence and locked batch retrieval for transactional outbox events.
 */
public interface OutboxRepository extends JpaRepository<OutboxEvent, UUID> {

    /**
     * Claims the oldest due row of each key (ties on created_at broken by outbox_id).
     *
     * @param now instant used to decide which rows are due
     * @param limit maximum number of events to claim
     * @return the claimed events ordered from oldest to newest
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@jakarta.persistence.QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("""
            select e from OutboxEvent e
            where ((e.status in (PENDING, FAILED)
                and (e.nextAttemptAt is null or e.nextAttemptAt <= :now))
              or (e.status = IN_PROGRESS and e.leaseUntil <= :now))
              and e.status <> PARKED
              and not exists (
                select 1 from OutboxEvent older
                where older.messageKey = e.messageKey
                  and older.status not in (PUBLISHED, PARKED)
                  and (older.createdAt < e.createdAt
                    or (older.createdAt = e.createdAt and older.outboxId < e.outboxId)))
            order by e.createdAt asc, e.outboxId asc
            """)
    List<OutboxEvent> takeEligible(Instant now, Limit limit);

    /**
     * @param id row identifier
     * @param token persisted claim token
     * @param now lease validity instant
     * @return whether this unexpired lease still belongs to the worker
     */
    @Query("""
            select count(e) > 0 from OutboxEvent e
            where e.outboxId = :id and e.leaseToken = :token
              and e.status = IN_PROGRESS and e.leaseUntil > :now
            """)
    boolean hasActiveLease(UUID id, UUID token, Instant now);

    /**
     * Locks an owned row for atomic finalization against concurrent reclamation.
     *
     * @param id row identifier
     * @param token persisted claim token
     * @param now lease validity instant
     * @return owned row, or empty for an expired or stale worker
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select e from OutboxEvent e
            where e.outboxId = :id and e.leaseToken = :token
              and e.status = IN_PROGRESS and e.leaseUntil > :now
            """)
    Optional<OutboxEvent> lockOwned(UUID id, UUID token, Instant now);

    /**
     * Locks an unfinished claim for cleanup without touching a reclaimed lease.
     *
     * @param id row identifier
     * @param token persisted claim token
     * @return matching claimed row, even if expired but not reclaimed
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select e from OutboxEvent e
            where e.outboxId = :id and e.leaseToken = :token and e.status = IN_PROGRESS
            """)
    Optional<OutboxEvent> lockClaim(UUID id, UUID token);

    // #9813 - a physical delete, the exception to "nothing is ever deleted":
    // a published row is delivery bookkeeping already on Kafka, and a soft
    // delete would keep the table growing and defeat the retention.
    // The LIMIT keeps each statement's locks short, oldest rows first.
    /**
     * Deletes published rows only; other statuses are never removed.
     *
     * @param cutoff rows published strictly before this instant are deleted
     * @param limit most rows deleted by this call
     * @return how many rows were deleted
     */
    @Transactional
    @Modifying
    @Query(value = """
            DELETE FROM outbox_events
            WHERE status = 'PUBLISHED' AND published_at < :cutoff
            ORDER BY published_at
            LIMIT :limit
            """, nativeQuery = true)
    int deletePublishedBefore(@Param("cutoff") Instant cutoff, @Param("limit") int limit);
}
