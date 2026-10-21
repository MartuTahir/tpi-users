package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Persistence for {@link LoginHistory}. */
public interface LoginHistoryRepository extends JpaRepository<LoginHistory, UUID>, JpaSpecificationExecutor<LoginHistory> {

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
     * Checks whether the user has at least one active login history row inside
     * the retention window.
     *
     * @param userId the user identifier
     * @param since logins earlier than this instant do not count as history
     * @return {@code true} when at least one active row in the window exists
     */
    @Query("""
            select count(l) > 0
            from LoginHistory l
            where l.userId = :userId
              and l.deletedAt is null
              and l.loggedInAt >= :since
            """)
    boolean existsByUserIdAndDeletedAtIsNull(UUID userId, @Param("since") Instant since);

    /**
     * Same-device logins inside the retention window, normalized browser+OS.
     * @param userId the user identifier
     * @param browserFamily parsed browser family
     * @param osFamily parsed OS family
     * @param since history start instant
     * @return {@code true} when a matching active row exists
     */
    @Query("""
            select count(l) > 0
            from LoginHistory l
            where l.userId = :userId
              and l.deletedAt is null
              and l.loggedInAt >= :since
              and l.browserFamily = :browserFamily
              and l.osFamily = :osFamily
            """)
    boolean existsByUserIdAndDevice(
            @Param("userId") UUID userId,
            @Param("browserFamily") String browserFamily,
            @Param("osFamily") String osFamily,
            @Param("since") Instant since);

    /**
     * Same-country logins inside the retention window; null city matches any city.
     * @param userId the user identifier
     * @param country ISO-3166-1 alpha-2 country
     * @param city the city, or {@code null}
     * @param since history start instant
     * @return {@code true} when a matching active row exists
     */
    @Query("""
            select count(l) > 0
            from LoginHistory l
            where l.userId = :userId
              and l.deletedAt is null
              and l.loggedInAt >= :since
              and l.country = :country
              and (:city is null or l.city = :city)
            """)
    boolean existsByUserIdAndPlace(
            @Param("userId") UUID userId,
            @Param("country") String country,
            @Param("city") String city,
            @Param("since") Instant since);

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
