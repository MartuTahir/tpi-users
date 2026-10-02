package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserProfileDetails;
import org.springframework.data.jpa.repository.JpaRepository;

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
}
