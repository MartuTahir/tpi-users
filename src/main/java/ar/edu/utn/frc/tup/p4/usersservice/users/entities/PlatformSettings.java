package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.AuditedTable;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.BaseAuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * The platform-wide switches an ADMIN can change without a redeploy. There is
 * exactly one row, created by the migration.
 */
@Entity
@Table(name = "platform_settings")
@AuditedTable
public class PlatformSettings extends BaseAuditableEntity {

    /** Id of the single row. */
    public static final UUID ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    /** Whether a student must link a Git provider to finish onboarding. */
    @Column(name = "git_link_required", nullable = false)
    private boolean gitLinkRequired;

    /**
     * JPA only: the row is created by the migration or through {@link #create}.
     */
    protected PlatformSettings() {
        // Empty: JPA instantiates entities through this constructor.
    }

    /**
     * Creates the single row, for the case where it went missing.
     *
     * @return a new row holding the default requirement
     */
    public static PlatformSettings create() {
        PlatformSettings p = new PlatformSettings();
        p.setId(ID);
        p.gitLinkRequired = true;
        Instant now = Instant.now();
        p.setCreatedAt(now);
        p.setUpdatedAt(now);
        return p;
    }

    /**
     * Returns whether a student must link a Git provider to finish onboarding.
     *
     * @return the stored switch, before the provider-availability rule
     */
    public boolean isGitLinkRequired() {
        return gitLinkRequired;
    }

    /**
     * Sets whether a student must link a Git provider to finish onboarding.
     *
     * @param required the new value of the switch
     */
    public void setGitLinkRequired(boolean required) {
        this.gitLinkRequired = required;
    }
}
