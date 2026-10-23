package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/**
 * Snapshot of the {@code legal_settings} row taken right before one of its
 * updates. Read-only: the audit listener writes these rows, the application
 * never does.
 */
@Entity
@Immutable
@Table(name = "legal_settings_audit")
@SuppressWarnings("PMD.AtLeastOneConstructor")
public class LegalSettingsAudit extends AuditRecord {

    /** Minimum number of days between publishing two terms versions. */
    @Column(name = "min_days_between_versions")
    private int minDaysBetweenVersions;

    /** Locale used when a requested one has no content for a version. */
    @Column(name = "fallback_locale")
    private String fallbackLocale;

    /**
     * JPA only: audit rows are never created by the application.
     */
    protected LegalSettingsAudit() {
        // Empty: JPA instantiates entities through this constructor.
    }

    /**
     * Returns the cooldown between published versions.
     *
     * @return the cooldown, in days
     */
    public int getMinDaysBetweenVersions() {
        return minDaysBetweenVersions;
    }

    /**
     * Returns the fallback locale.
     *
     * @return the locale
     */
    public String getFallbackLocale() {
        return fallbackLocale;
    }
}
