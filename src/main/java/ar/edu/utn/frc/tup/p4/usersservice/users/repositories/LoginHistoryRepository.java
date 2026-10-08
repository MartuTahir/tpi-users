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
     * Checks whether the user has at least one active login history row.
     *
     * @param userId the user identifier
     * @return {@code true} when at least one active row exists
     */
    boolean existsByUserIdAndDeletedAtIsNull(UUID userId);

    /**
     * Checks whether the user has logged in with the given browser and OS family.
     *
     * @param userId the user identifier
     * @param browserFamily parsed browser family
     * @param osFamily parsed OS family
     * @return {@code true} when a matching active row exists
     */
    boolean existsByUserIdAndBrowserFamilyAndOsFamilyAndDeletedAtIsNull(
            UUID userId, String browserFamily, String osFamily);

    /**
     * Checks whether the user has logged in from the given country and city.
     *
     * @param userId the user identifier
     * @param country ISO-3166-1 alpha-2 country
     * @param city the city, or {@code null}
     * @return {@code true} when a matching active row exists
     */
    boolean existsByUserIdAndCountryAndCityAndDeletedAtIsNull(
            UUID userId, String country, String city);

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
