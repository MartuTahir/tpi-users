package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.AuditedTable;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.BaseAuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/** A user's opt-in choice for a staff access lifecycle notification. */
@Entity
@Table(name = "notification_preferences")
@AuditedTable
public class NotificationPreference extends BaseAuditableEntity {

    /** Maximum length of the persisted preference key. */
    private static final int PREFERENCE_KEY_MAX_LENGTH = 40;

    /** Closed set of lifecycle notifications that users may control. */
    public enum PreferenceKey {
        /** A new PROFESSOR access request awaits review. */
        STAFF_ACCESS_REQUESTED,
        /** A PROFESSOR access request was approved. */
        STAFF_ACCESS_APPROVED,
        /** A PROFESSOR access request was rejected. */
        STAFF_ACCESS_REJECTED;

        /**
         * A missing row stays on until the person turns the notice off.
         * @return whether a missing row counts as enabled
         */
        public boolean enabledWhenMissing() {
            return true;
        }
    }

    /** User whose profile owns the preference. */
    @Column(name = "user_id", nullable = false, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID userId;

    /** Closed lifecycle notification key. */
    @Enumerated(EnumType.STRING)
    @Column(name = "preference_key", nullable = false, length = PREFERENCE_KEY_MAX_LENGTH)
    private PreferenceKey preferenceKey;

    /** Whether the user receives the matching lifecycle notification. */
    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    /** JPA constructor for materializing stored preferences. */
    protected NotificationPreference() {
        // JPA constructor.
    }

    /**
     * Creates a preference row for one user and one closed key.
     * @param userId the owning user
     * @param preferenceKey the notification key
     * @param enabled whether delivery is enabled
     * @return the new preference row
     */
    public static NotificationPreference create(UUID userId, PreferenceKey preferenceKey,
                                                boolean enabled) {
        if (userId == null || preferenceKey == null) {
            throw new IllegalArgumentException("User and preference key are required");
        }
        NotificationPreference preference = new NotificationPreference();
        Instant now = Instant.now();
        preference.setId(UUID.randomUUID());
        preference.setCreatedAt(now);
        preference.setUpdatedAt(now);
        preference.userId = userId;
        preference.preferenceKey = preferenceKey;
        preference.enabled = enabled;
        return preference;
    }

    /**
     * Sets the enabled value and update timestamp.
     * @param newEnabled whether delivery is enabled
     */
    public void setEnabled(boolean newEnabled) {
        this.enabled = newEnabled;
        setUpdatedAt(Instant.now());
    }

    /**
     * Returns the owning user's identifier.
     * @return the user id
     */
    public UUID getUserId() {
        return userId;
    }

    /**
     * Returns the closed lifecycle key.
     * @return the preference key
     */
    public PreferenceKey getPreferenceKey() {
        return preferenceKey;
    }

    /**
     * Reports whether the matching lifecycle notification is enabled.
     * @return {@code true} when delivery is enabled
     */
    public boolean isEnabled() {
        return enabled;
    }
}
