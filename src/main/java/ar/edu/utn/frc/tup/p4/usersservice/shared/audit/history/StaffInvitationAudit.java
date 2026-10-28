package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.StaffInvitationState;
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
 * Snapshot of a {@code staff_invitations} row taken right before one of its
 * updates. Read-only: the audit listener writes these rows, the application
 * never does. The token hash is not audited, so it is not here either.
 */
@Entity
@Immutable
@Table(name = "staff_invitations_audit")
@SuppressWarnings({"PMD.AtLeastOneConstructor", "PMD.TooManyFields", "PMD.CommentSize"})
public class StaffInvitationAudit extends AuditRecord {

    /** Organization the invitation belonged to at the time of the snapshot, or null for platform. */
    @Column(name = "organization_id", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID organizationId;

    /** Whitelist entry the invitation was issued for. */
    @Column(name = "whitelist_entry_id", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID whitelistEntryId;

    /** Address the invitation was sent to. */
    @Column(name = "email")
    private String email;

    /** Role the invitation grants. */
    @Enumerated(EnumType.STRING)
    @Column(name = "role")
    private Role role;

    /** Person who issued the invitation. */
    @Column(name = "inviter_id", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID inviterId;

    /** Where the invitation stands. */
    @Enumerated(EnumType.STRING)
    @Column(name = "state")
    private StaffInvitationState state;

    /** How many times the invitation was re-issued. */
    @Column(name = "generation")
    private int generation;

    /** Instant the invitation stops being valid. */
    @Column(name = "expires_at")
    private Instant expiresAt;

    /** Instant the invitation was accepted, if it was. */
    @Column(name = "accepted_at")
    private Instant acceptedAt;

    /** Instant the invitation was revoked, if it was. */
    @Column(name = "revoked_at")
    private Instant revokedAt;

    /**
     * JPA only: audit rows are never created by the application.
     */
    protected StaffInvitationAudit() {
        // Empty: JPA instantiates entities through this constructor.
    }

    /**
     * Returns the organization the invitation belonged to.
     * @return the captured organization identifier, or null for platform invitations
     */
    public UUID getOrganizationId() {
        return organizationId;
    }

    /**
     * Returns the whitelist entry the invitation was issued for.
     *
     * @return the entry id
     */
    public UUID getWhitelistEntryId() {
        return whitelistEntryId;
    }

    /**
     * Returns the address the invitation was sent to.
     *
     * @return the email
     */
    public String getEmail() {
        return email;
    }

    /**
     * Returns the role the invitation grants.
     *
     * @return the role
     */
    public Role getRole() {
        return role;
    }

    /**
     * Returns the person who issued the invitation.
     *
     * @return the inviter id
     */
    public UUID getInviterId() {
        return inviterId;
    }

    /**
     * Returns where the invitation stands.
     *
     * @return the state
     */
    public StaffInvitationState getState() {
        return state;
    }

    /**
     * Returns how many times the invitation was re-issued.
     *
     * @return the generation
     */
    public int getGeneration() {
        return generation;
    }

    /**
     * Returns when the invitation stops being valid.
     *
     * @return the expiry instant
     */
    public Instant getExpiresAt() {
        return expiresAt;
    }

    /**
     * Returns when the invitation was accepted.
     *
     * @return the acceptance instant, or {@code null} while it is pending
     */
    public Instant getAcceptedAt() {
        return acceptedAt;
    }

    /**
     * Returns when the invitation was revoked.
     *
     * @return the revocation instant, or {@code null} while it is not revoked
     */
    public Instant getRevokedAt() {
        return revokedAt;
    }
}
