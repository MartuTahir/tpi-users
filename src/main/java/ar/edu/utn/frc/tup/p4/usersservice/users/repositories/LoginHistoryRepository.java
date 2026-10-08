package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.dto.LastLoginProjection;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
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

    /**
     * Latest recorded non-deleted login instant grouped by user id.
     *
     * @param userIds non-empty collection of user identifiers
     * @return one projection row per user that has at least one active login
     */
    @Query("""
            select l.userId as userId, max(l.loggedInAt) as lastLoginAt
            from LoginHistory l
            where l.userId in :userIds and l.deletedAt is null
            group by l.userId
            """)
    List<LastLoginProjection> findLastLoginByUserIds(@Param("userIds") Collection<UUID> userIds);
}
