package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/**
 * Snapshot of the {@code platform_settings} row taken right before one of its
 * updates. Read-only: the audit listener writes these rows, the application
 * never does.
 */
@Entity
@Immutable
@Table(name = "platform_settings_audit")
@SuppressWarnings("PMD.AtLeastOneConstructor")
public class PlatformSettingsAudit extends AuditRecord {

    /** Whether students had to link a Git provider at the time of the snapshot. */
    @Column(name = "git_link_required")
    private boolean gitLinkRequired;

    /**
     * JPA only: audit rows are never created by the application.
     */
    protected PlatformSettingsAudit() {
        // Empty: JPA instantiates entities through this constructor.
    }

    /**
     * Returns whether students had to link a Git provider.
     *
     * @return the switch as it was before the update
     */
    public boolean isGitLinkRequired() {
        return gitLinkRequired;
    }
}
