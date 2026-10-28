package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.NotificationPreference;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.NotificationPreference.PreferenceKey;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.NotificationPreferenceRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

/** Reads and updates a user's staff lifecycle notification preferences. */
@Service
public class NotificationPreferenceService {

    /** Persistence for per-user preference values. */
    private final NotificationPreferenceRepository preferenceRepository;

    /** Active accounts, used to reject unknown and deleted users. */
    private final UserRepository users;

    /** Each write commits on its own, so a lost insert can be read again. */
    private final TransactionTemplate writes;

    /**
     * @param repository preference persistence
     * @param userRepository active account lookup
     * @param transactionManager opens a fresh transaction for each write
     */
    @Autowired
    public NotificationPreferenceService(NotificationPreferenceRepository repository,
                                         UserRepository userRepository,
                                         PlatformTransactionManager transactionManager) {
        this(repository, userRepository, newWriteTemplate(transactionManager));
    }

    /**
     * @param repository preference persistence
     * @param userRepository active account lookup
     * @param writeTemplate transaction used for each insert or update
     */
    public NotificationPreferenceService(NotificationPreferenceRepository repository,
                                         UserRepository userRepository,
                                         TransactionTemplate writeTemplate) {
        this.preferenceRepository = repository;
        this.users = userRepository;
        this.writes = writeTemplate;
    }

    /**
     * Missing rows resolve to enabled so existing users keep receiving notices.
     * @param userId owner of the preferences
     * @return all closed keys and their resolved values
     */
    public Map<PreferenceKey, Boolean> getPreferences(UUID userId) {
        requireExistingUser(userId);
        Map<PreferenceKey, Boolean> result = new EnumMap<>(PreferenceKey.class);
        for (PreferenceKey key : PreferenceKey.values()) {
            result.put(key, key.enabledWhenMissing());
        }
        for (NotificationPreference row : preferenceRepository.findByUserId(userId)) {
            result.put(row.getPreferenceKey(), row.isEnabled());
        }
        return Map.copyOf(result);
    }

    /** Reads preferences only when the account belongs to the trusted namespace.
     * @param userId account whose preferences are requested
     * @param organizationId trusted organization scope
     * @return resolved preferences
     */
    public Map<PreferenceKey, Boolean> getPreferences(UUID userId, UUID organizationId) {
        users.findByOrganizationIdAndIdAndDeletedAtIsNull(organizationId, userId)
                .orElseThrow(ApiException::routeNotFound);
        return getPreferences(userId);
    }

    /**
     * Reads one key. A missing row uses the key's default.
     * @param userId owner of the preference
     * @param key closed preference key
     * @return whether that notice is enabled
     */
    public boolean isEnabled(UUID userId, PreferenceKey key) {
        if (key == null) {
            throw new IllegalArgumentException("Preference key is required");
        }
        return preferenceRepository.findByUserIdAndPreferenceKey(userId, key)
                .map(NotificationPreference::isEnabled)
                .orElse(key.enabledWhenMissing());
    }

    /**
     * Updates only the preference belonging to the supplied user.
     * Two first saves for the same person and key: the loser reads the winner's row.
     * @param userId owner of the preference
     * @param key closed preference key
     * @param enabled desired value
     * @return the persisted preference
     */
    public NotificationPreference updatePreference(UUID userId, PreferenceKey key, boolean enabled) {
        requireExistingUser(userId);
        if (key == null) {
            throw new IllegalArgumentException("Preference key is required");
        }
        try {
            return writes.execute(status -> persist(userId, key, enabled));
        } catch (DataIntegrityViolationException raced) {
            return writes.execute(status -> overwrite(userId, key, enabled, raced));
        }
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

    private NotificationPreference persist(UUID userId, PreferenceKey key, boolean enabled) {
        NotificationPreference preference = preferenceRepository
                .findByUserIdAndPreferenceKey(userId, key)
                .orElse(null);
        if (preference == null) {
            return preferenceRepository.saveAndFlush(
                    NotificationPreference.create(userId, key, enabled));
        }
        preference.setEnabled(enabled);
        return preferenceRepository.save(preference);
    }

    private NotificationPreference overwrite(UUID userId, PreferenceKey key, boolean enabled,
                                             DataIntegrityViolationException raced) {
        NotificationPreference preference = preferenceRepository
                .findByUserIdAndPreferenceKey(userId, key)
                .orElseThrow(() -> raced);
        preference.setEnabled(enabled);
        return preferenceRepository.save(preference);
    }

    private void requireExistingUser(UUID userId) {
        if (userId == null) {
            throw new IllegalArgumentException("User id is required");
        }
        if (users.findByIdAndDeletedAtIsNull(userId).isEmpty()) {
            throw ApiException.userNotFound();
        }
    }

    private static TransactionTemplate newWriteTemplate(PlatformTransactionManager transactionManager) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }
}
