package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * Snapshot of an {@code email_whitelist} row taken right before one of its
 * updates. Read-only: the audit listener writes these rows, the application
 * never does.
 */
@Entity
@Immutable
@Table(name = "email_whitelist_audit")
@SuppressWarnings("PMD.AtLeastOneConstructor")
public class EmailWhitelistAudit extends AuditRecord {

    /** Organization scope at the time of the snapshot, or null for platform. */
    @Column(name = "organization_id", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID organizationId;

    /** Authorized email. */
    @Column(name = "email")
    private String email;

    /** Role the email was authorized to receive. */
    @Enumerated(EnumType.STRING)
    @Column(name = "role")
    private Role role;

    /** Admin who authorized the email. */
    @Column(name = "added_by", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID addedBy;

    /** Instant the entry was logically deleted, if it was. */
    @Column(name = "deleted_at")
    private Instant deletedAt;

    /**
 * JPA only: audit rows are never created by the application.
 */
    protected EmailWhitelistAudit() {
        // Empty: JPA instantiates entities through this constructor.
    }

    /**
 * Returns the authorized email.
 *
 * @return the email
 */
    public String getEmail() {
        return email;
    }

    /**
 * Returns the organization scope at the time of the snapshot.
 * @return the captured organization identifier, or null for platform entries
 */
    public UUID getOrganizationId() {
        return organizationId;
    }

    /**
 * Returns the role the email was authorized to receive.
 *
 * @return the role
 */
    public Role getRole() {
        return role;
    }

    /**
 * Returns the admin who authorized the email.
 *
 * @return the admin id
 */
    public UUID getAddedBy() {
        return addedBy;
    }

    /**
 * Returns when the entry was logically deleted.
 *
 * @return the deletion instant, or {@code null} when the entry was active
 */
    public Instant getDeletedAt() {
        return deletedAt;
    }
}
