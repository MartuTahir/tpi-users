package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Persistence for {@link LoginHistory}. */
public interface LoginHistoryRepository extends JpaRepository<LoginHistory, UUID> {

    /**
     * A user's active logins.
     *
     * @param userId the user whose history is read
     * @return their active rows, in no particular order
     */
    List<LoginHistory> findByUserIdAndDeletedAtIsNull(UUID userId);

    /**
     * One page of a user's active logins.
     *
     * @param userId the user whose history is read
     * @param pageable page bounds and deterministic ordering
     * @return the page and totals, excluding soft-deleted rows
     */
    Page<LoginHistory> findByUserIdAndDeletedAtIsNull(UUID userId, Pageable pageable);

    // #131 - a physical delete: a soft delete would keep the IP the retention exists
    // to remove. The LIMIT keeps each statement's locks short.
    /**
     * @param cutoff logins strictly before this instant are deleted
     * @param limit most rows deleted by this call
     * @return how many rows were deleted
     */
    @Transactional
    @Modifying
    @Query(value = "DELETE FROM login_history WHERE logged_in_at < :cutoff LIMIT :limit", nativeQuery = true)
    int deleteLoggedInBefore(@Param("cutoff") Instant cutoff, @Param("limit") int limit);
}
