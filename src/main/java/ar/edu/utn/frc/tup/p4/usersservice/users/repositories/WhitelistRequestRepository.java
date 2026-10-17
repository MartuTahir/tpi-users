package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence access for whitelist join requests.
 */
// The cursor query documents one @param per cursor argument, which takes more
// than the six comment lines PMD allows.
@SuppressWarnings("PMD.CommentSize")
public interface WhitelistRequestRepository extends JpaRepository<WhitelistRequest, UUID>, JpaSpecificationExecutor<WhitelistRequest>,
        WhitelistRequestCounts {

    /**
     * Lists requests in the given review status.
     *
     * @param status the request status to filter by
     * @return matching requests
     */
    List<WhitelistRequest> findAllByStatus(RequestStatus status);

    /**
     * Lists requests submitted by the given user.
     *
     * @param requestedBy the requester's user id
     * @return matching requests
     */
    List<WhitelistRequest> findAllByRequestedBy(UUID requestedBy);

    /**
     * Loads a request under a write lock, so a second admin resolving the same
     * request waits and then sees it already resolved.
     *
     * @param id the request id
     * @return the locked request, or empty when it does not exist
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from WhitelistRequest r where r.id = :id")
    Optional<WhitelistRequest> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Finds the pending row through its unique generated-column index, without
     * gap-locking an absent email. The caller then locks the primary-key row.
     * @param email normalized requested email
     * @return the pending request identifier, if present
     */
    @Query(value = "select id from whitelist_requests where pending_email = :email", nativeQuery = true)
    Optional<String> findPendingIdByEmail(@Param("email") String email);

    /**
     * Due requests after a fairness cursor, ordered by (expiration time, id):
     * a row that falls due later sorts after the cursor whatever its id.
     * @param now expiration cutoff
     * @param afterExpiresAt expiration of the last attempted row, or null to start
     * @param afterId id of the last attempted row, or null to start
     * @param limit maximum number of candidates
     * @return due candidates; eligibility is rechecked under lock
     */
    @Query("""
            select new ar.edu.utn.frc.tup.p4.usersservice.users.repositories.DueRequest(r.id, r.expiresAt)
            from WhitelistRequest r
            where r.status = ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus.PENDING
              and r.expiresAt <= :now
              and (:afterId is null or r.expiresAt > :afterExpiresAt
                   or (r.expiresAt = :afterExpiresAt and r.id > :afterId))
            order by r.expiresAt, r.id
            """)
    List<DueRequest> findDue(Instant now, Instant afterExpiresAt, UUID afterId, Limit limit);

    /**
     * Claims one still-due pending row, skipping a competing transaction's lock.
     * @param id candidate identifier
     * @param now expiration cutoff
     * @return the claimed managed entity, or empty if locked or no longer due
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@jakarta.persistence.QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("""
            select r from WhitelistRequest r where r.id = :id
              and r.status = ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus.PENDING
              and r.expiresAt <= :now
            """)
    Optional<WhitelistRequest> findDueByIdForUpdate(UUID id, Instant now);
}
