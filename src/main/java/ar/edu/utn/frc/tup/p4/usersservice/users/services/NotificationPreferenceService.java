package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.NotificationPreference;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.NotificationPreference.PreferenceKey;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.NotificationPreferenceRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

/** Reads and updates a user's staff lifecycle notification preferences. */
@Service
public class NotificationPreferenceService {

    /** Persistence for per-user preference values. */
    private final NotificationPreferenceRepository preferenceRepository;

    /** @param repository preference persistence */
    public NotificationPreferenceService(NotificationPreferenceRepository repository) {
        this.preferenceRepository = repository;
    }

    /**
     * Missing rows resolve to enabled so existing users keep receiving notices.
     * @param userId owner of the preferences
     * @return all closed keys and their resolved values
     */
    @Transactional(readOnly = true)
    public Map<PreferenceKey, Boolean> getPreferences(UUID userId) {
        requireUser(userId);
        Map<PreferenceKey, Boolean> result = new EnumMap<>(PreferenceKey.class);
        for (PreferenceKey key : PreferenceKey.values()) {
            result.put(key, preferenceRepository.findByUserIdAndPreferenceKey(userId, key)
                    .map(NotificationPreference::isEnabled).orElse(true));
        }
        return Map.copyOf(result);
    }

    /**
     * Updates only the preference belonging to the supplied user.
     * @param userId owner of the preference
     * @param key closed preference key
     * @param enabled desired value
     * @return the persisted preference
     */
    @Transactional
    public NotificationPreference updatePreference(UUID userId, PreferenceKey key,
                                                   boolean enabled) {
        requireUser(userId);
        if (key == null) {
            throw new IllegalArgumentException("Preference key is required");
        }
        NotificationPreference preference = preferenceRepository
                .findByUserIdAndPreferenceKey(userId, key)
                .orElseGet(() -> NotificationPreference.create(userId, key, enabled));
        preference.setEnabled(enabled);
        return preferenceRepository.save(preference);
    }

    /**
     * Updates a client supplied key after validating it against the closed set.
     * @param userId owner of the preference
     * @param key client supplied closed key
     * @param enabled desired value
     * @return the persisted preference
     */
    @Transactional
    public NotificationPreference updatePreference(UUID userId, String key, boolean enabled) {
        return updatePreference(userId, parseKey(key), enabled);
    }

    /**
     * Parses a client supplied key against the closed preference enum.
     * @param key client supplied key
     * @return the matching closed enum key
     */
    public PreferenceKey parseKey(String key) {
        if (key == null) {
            throw new IllegalArgumentException("Preference key is required");
        }
        try {
            return PreferenceKey.valueOf(key);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Unknown notification preference", exception);
        }
    }

    private static void requireUser(UUID userId) {
        if (userId == null) {
            throw new IllegalArgumentException("User id is required");
        }
    }
}
