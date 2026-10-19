package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.AuditedTable;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.BaseAuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.util.UUID;

/**
 * Single-row configuration for the legal/terms feature (DEC-T12/T16): grows
 * by adding columns, never a hardcoded property. Never deleted, so a plain
 * {@code @AuditedTable} entity (no soft-delete) is enough.
 */
@Entity
@Table(name = "legal_settings")
@AuditedTable
public class LegalSettings extends BaseAuditableEntity {

    /** Fixed id of the single row, seeded by the migration. */
    public static final UUID SINGLETON_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    /** Minimum number of days between publishing two versions (DEC-T05). */
    @Column(name = "min_days_between_versions")
    private int minDaysBetweenVersions;

    /** Locale used when a requested one has no content for a version (DEC-T16). */
    @Column(name = "fallback_locale")
    private String fallbackLocale;

    /**
     * JPA only: the single row is seeded by a migration, never created in code.
     */
    protected LegalSettings() {
        // Empty: JPA instantiates entities through this constructor.
    }

    /**
     * Changes the configured cooldown between published versions.
     *
     * @param newMinDaysBetweenVersions the new cooldown, in days
     * @throws IllegalArgumentException if negative
     */
    public void changeMinDaysBetweenVersions(int newMinDaysBetweenVersions) {
        if (newMinDaysBetweenVersions < 0) {
            throw new IllegalArgumentException("minDaysBetweenVersions cannot be negative");
        }
        this.minDaysBetweenVersions = newMinDaysBetweenVersions;
    }

    /**
     * Changes the configured fallback locale.
     *
     * @param newFallbackLocale the new fallback locale
     */
    public void changeFallbackLocale(String newFallbackLocale) {
        if (newFallbackLocale == null || newFallbackLocale.isBlank()) {
            throw new IllegalArgumentException("fallbackLocale cannot be blank");
        }
        this.fallbackLocale = newFallbackLocale;
    }

    /** @return the configured cooldown between published versions, in days */
    public int getMinDaysBetweenVersions() {
        return minDaysBetweenVersions;
    }

    /** @return the configured fallback locale */
    public String getFallbackLocale() {
        return fallbackLocale;
    }
}
