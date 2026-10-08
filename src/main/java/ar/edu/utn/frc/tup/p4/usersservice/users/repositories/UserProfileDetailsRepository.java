package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.dto.LastLoginProjection;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserProfileDetails;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence for the extended profile data of {@link UserProfileDetails}. */
public interface UserProfileDetailsRepository extends JpaRepository<UserProfileDetails, UUID> {

    /**
     * The active row for a user, if it was ever created.
     *
     * @param userId the id of the user
     * @return the active row, or empty when none exists yet
     */
    Optional<UserProfileDetails> findByUserIdAndDeletedAtIsNull(UUID userId);

    /**
     * The last completed login of each user, read from {@code last_access_at}.
     * Not from login_history: that table is purged on a retention window (#131).
     *
     * @param userIds non-empty collection of user identifiers
     * @return one row per user whose active profile details record an access
     */
    @Query("""
            select d.userId as userId, d.lastAccessAt as lastLoginAt
            from UserProfileDetails d
            where d.userId in :userIds and d.deletedAt is null and d.lastAccessAt is not null
            """)
    List<LastLoginProjection> findLastLoginByUserIds(@Param("userIds") Collection<UUID> userIds);
}
