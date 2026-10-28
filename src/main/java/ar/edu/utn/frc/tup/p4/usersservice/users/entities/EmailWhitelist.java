package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.AuditedTable;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.BaseSoftDeletableEntity;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

/**
 * Authorized emails: an address lands here before registration, with the role
 * it will receive. Rows are never deleted, only soft-deleted, so the
 * authorization history stays auditable.
 */
@Entity
@Table(name = "email_whitelist")
@AuditedTable
public class EmailWhitelist extends BaseSoftDeletableEntity {

    /** Authorized email, stored in lowercase. */
    private String email;

    /** Organization context for the authorized address, or null for platform setup. */
    @Column(name = "organization_id", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID organizationId;

    /** Role the email is authorized to receive. */
    @Enumerated(EnumType.STRING)
    @Column(name = "role")
    private Role role;

    /** Admin who authorized the email. */
    @Column(name = "added_by", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID addedBy;

    /**
 * JPA only: entities are created through {@link #create}.
 */
    protected EmailWhitelist() {
        // Empty: JPA instantiates entities through this constructor.
    }

    /**
 * Creates a whitelist entry for the given email and role.
 *
 * @param email the authorized email, stored in lowercase
 * @param role the role granted to that email
 * @param addedBy the admin who authorized it
 * @return the new whitelist entry
 */
    public static EmailWhitelist create(String email, Role role, UUID addedBy) {
        return createForOrganization(null, email, role, addedBy);
    }

    /**
 * Creates an authorized email in the supplied organization.
 * @param addedBy account that authorized the email
 * @param email the account email address.
 * @param organizationId the organization identifier that scopes the operation.
 * @param role role granted by the whitelist entry
 * @return the newly created whitelist entry
 */
    public static EmailWhitelist createForOrganization(UUID organizationId, String email, Role role, UUID addedBy) {
        EmailWhitelist w = new EmailWhitelist();
        w.setId(UUID.randomUUID());
        w.organizationId = organizationId;
        w.email = email.toLowerCase(Locale.ROOT);
        w.role = role;
        w.addedBy = addedBy;
        Instant now = Instant.now();
        w.setCreatedAt(now);
        w.setUpdatedAt(now);
        return w;
    }

    /**
 * Marks the entry as deleted, keeping the row for the audit trail.
 */
    public void remove() {
        setDeletedAt(Instant.now());
    }

    /**
 * Returns the authorized email.
 *
 * @return the email, in lowercase
 */
    public String getEmail() {
        return email;
    }

    /**
 * Returns the owning organization, or null for a platform entry.
 * @return the owning organization identifier, or null for a platform entry
 */
    public UUID getOrganizationId() {
        return organizationId;
    }

    /**
 * Returns the role granted to the email.
 *
 * @return the authorized role
 */
    public Role getRole() {
        return role;
    }

    /**
     * Returns the admin who authorized the email.
     *
     * @return the admin id, or {@code null} when it was not a person
     */
    public UUID getAddedBy() {
        return addedBy;
    }
}
