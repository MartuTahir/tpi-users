package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.NotificationPreference;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.NotificationPreference.PreferenceKey;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence for the user's closed-set notification preferences. */
public interface NotificationPreferenceRepository
        extends JpaRepository<NotificationPreference, UUID> {

    /** Finds one preference without ever crossing the supplied user's boundary.
     * @param userId the owning user id
     * @param preferenceKey the closed notification key
     * @return the stored preference, if present
     */
    Optional<NotificationPreference> findByUserIdAndPreferenceKey(UUID userId,
                                                                   PreferenceKey preferenceKey);

    /**
     * Every stored preference for one user.
     * @param userId the owning user id
     * @return the stored rows, which may be empty
     */
    List<NotificationPreference> findByUserId(UUID userId);
}
