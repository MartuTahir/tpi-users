package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.AuditExclude;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.AuditedTable;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.BaseAuditableEntity;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.StaffInvitationState;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/** Defines StaffInvitation for staff invitations. */
@Entity
@Table(name = "staff_invitations")
@AuditedTable
public class StaffInvitation extends BaseAuditableEntity {
    /** Maximum persisted role-name length. */
    private static final int ROLE_MAX_LENGTH = 20;
    /** Maximum persisted email length. */
    private static final int EMAIL_MAX_LENGTH = 255;
    /** Length of an unpadded Base64url SHA-256 digest. */
    private static final int TOKEN_HASH_LENGTH = 43;
    /** MySQL column type used for UUID values. */
    private static final String UUID_COLUMN_DEFINITION = "CHAR(36)";
    /** Stores the whitelistEntryId value. */
    @Column(name = "whitelist_entry_id", nullable = false, columnDefinition = UUID_COLUMN_DEFINITION)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID whitelistEntryId;

    /** Organization context copied from the authorized address. */
    @Column(name = "organization_id", columnDefinition = UUID_COLUMN_DEFINITION)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID organizationId;

    /** Stores the purpose value. */
    @Column(nullable = false, length = ROLE_MAX_LENGTH)
    private String purpose = "STAFF";

    /** Stores the email value. */
    @Column(nullable = false, length = EMAIL_MAX_LENGTH)
    private String email;

    /** Stores the role value. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = ROLE_MAX_LENGTH)
    private Role role;

    /** Stores the inviterId value. */
    @Column(name = "inviter_id", nullable = false, columnDefinition = UUID_COLUMN_DEFINITION)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID inviterId;

    /** Stores the requestId value. */
    @Column(name = "request_id", columnDefinition = UUID_COLUMN_DEFINITION)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID requestId;

    /** Stores the userId value. */
    @Column(name = "user_id", columnDefinition = UUID_COLUMN_DEFINITION)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID userId;

    /** Stores the state value. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = ROLE_MAX_LENGTH)
    private StaffInvitationState state;

    /** Stores the generation value. */
    @Column(nullable = false)
    private int generation;

    /** Stores the tokenHash value. */
    @AuditExclude
    @Column(name = "token_hash", nullable = false, unique = true, length = TOKEN_HASH_LENGTH,
            columnDefinition = "CHAR(" + TOKEN_HASH_LENGTH + ")")
    private String tokenHash;

    /** Stores the expiresAt value. */
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    /** Stores the acceptedAt value. */
    @Column(name = "accepted_at")
    private Instant acceptedAt;

    /** Stores the revokedAt value. */
    @Column(name = "revoked_at")
    private Instant revokedAt;

    /**
     * Performs the StaffInvitation operation.
     * This implementation preserves the contract for subclasses.
     */
    protected StaffInvitation() {
        // Required by JPA.
    }

    /**
     * @param inviterId user issuing the invitation
     * @param tokenHash unique hash of the raw invitation token
     * @param expiresAt expiry instant for the link
     * @param whitelistEntry authorized address receiving the invitation
     * @return a new pending staff invitation
     */
    public static StaffInvitation create(EmailWhitelist whitelistEntry, UUID inviterId, String tokenHash,
                                         Instant expiresAt) {
        if (tokenHash == null || tokenHash.length() != TOKEN_HASH_LENGTH || expiresAt == null) {
            throw new IllegalArgumentException("Staff invitation token hash, generation, and expiry are required.");
        }
        StaffInvitation invitation = new StaffInvitation();
        invitation.setId(UUID.randomUUID());
        invitation.whitelistEntryId = whitelistEntry.getId();
        invitation.organizationId = whitelistEntry.getOrganizationId();
        invitation.email = whitelistEntry.getEmail();
        invitation.role = whitelistEntry.getRole();
        invitation.inviterId = inviterId;
        invitation.state = StaffInvitationState.ISSUED;
        invitation.generation = 1;
        invitation.tokenHash = tokenHash;
        invitation.expiresAt = expiresAt;
        Instant now = Instant.now();
        invitation.setCreatedAt(now);
        invitation.setUpdatedAt(now);
        return invitation;
    }

    /**
     * Performs the markRevoked operation.
     * This implementation preserves the contract for subclasses.
     * @param now the now value
     */
    public void markRevoked(Instant now) {
        if (isLive()) {
            state = StaffInvitationState.REVOKED;
            revokedAt = now;
            setUpdatedAt(now);
        }
    }

    /**
     * Performs the rotateToken operation.
     * This implementation preserves the contract for subclasses.
     * @param nextHash the nextHash value
     * @param nextExpiry the nextExpiry value
     */
    public void rotateToken(String nextHash, Instant nextExpiry) {
        if (!isLive() || nextHash == null || nextHash.length() != TOKEN_HASH_LENGTH || nextExpiry == null) {
            throw new IllegalStateException("Only a live invitation can be resent.");
        }
        tokenHash = nextHash;
        generation++;
        expiresAt = nextExpiry;
        state = StaffInvitationState.ISSUED;
        setUpdatedAt(Instant.now());
    }

    /**
     * Performs the markConsumed operation.
     * This implementation preserves the contract for subclasses.
     * @param now the now value
     */
    public void markConsumed(Instant now) {
        if (!isLive()) {
            throw new IllegalStateException("Only a live invitation can be consumed.");
        }
        state = StaffInvitationState.VERIFIED;
        acceptedAt = now;
        setUpdatedAt(now);
    }

    /**
     * Performs the markExpired operation.
     * This implementation preserves the contract for subclasses.
     * @param now the now value
     */
    public void markExpired(Instant now) {
        if (isLive()) {
            state = StaffInvitationState.EXPIRED;
            setUpdatedAt(now);
        }
    }

    /**
     * Performs the markSuperseded operation.
     * This implementation preserves the contract for subclasses.
     * @param now the now value
     */
    public void markSuperseded(Instant now) {
        if (isLive()) {
            state = StaffInvitationState.SUPERSEDED;
            acceptedAt = now;
            setUpdatedAt(now);
        }
    }

    /**
     * Performs the associateUser operation.
     * This implementation preserves the contract for subclasses.
     * @param existingUserId the existingUserId value
     */
    public void associateUser(UUID existingUserId) {
        userId = existingUserId;
        setUpdatedAt(Instant.now());
    }

    /**
     * @param originatingRequestId request that led to this invitation, if any
     */
    public void associateRequest(UUID originatingRequestId) {
        requestId = originatingRequestId;
        setUpdatedAt(Instant.now());
    }

    /**
     * Performs the markOtpPending operation.
     * This implementation preserves the contract for subclasses.
     */
    public void markOtpPending() {
        if (!isLive()) {
            throw new IllegalStateException("Only a live invitation can enter OTP_PENDING.");
        }
        state = StaffInvitationState.OTP_PENDING;
        setUpdatedAt(Instant.now());
    }

    /**
     * Performs the isLive operation.
     * This implementation preserves the contract for subclasses.
     * @return the operation result
     */
    public boolean isLive() {
        return state == StaffInvitationState.ISSUED || state == StaffInvitationState.REGISTERING
                || state == StaffInvitationState.OTP_PENDING;
    }

    /**
     * Performs the getWhitelistEntryId operation.
     * This implementation preserves the contract for subclasses.
     * @return the operation result
     */
    public UUID getWhitelistEntryId() {
        return whitelistEntryId;
    }

    /**
     * Returns the organization of the authorized address.
     * @return the organization identifier of the invitation
     */
    public UUID getOrganizationId() {
        return organizationId;
    }
    /**
     * Performs the getEmail operation.
     * This implementation preserves the contract for subclasses.
     * @return the operation result
     */
    public String getEmail() {
        return email;
    }
    /**
     * Performs the getRole operation.
     * This implementation preserves the contract for subclasses.
     * @return the operation result
     */
    public Role getRole() {
        return role;
    }
    /**
     * Performs the getInviterId operation.
     * This implementation preserves the contract for subclasses.
     * @return the operation result
     */
    public UUID getInviterId() {
        return inviterId;
    }
    /**
     * Performs the getRequestId operation.
     * This implementation preserves the contract for subclasses.
     * @return the operation result
     */
    public UUID getRequestId() {
        return requestId;
    }
    /**
     * Performs the getUserId operation.
     * This implementation preserves the contract for subclasses.
     * @return the operation result
     */
    public UUID getUserId() {
        return userId;
    }
    /**
     * Performs the getState operation.
     * This implementation preserves the contract for subclasses.
     * @return the operation result
     */
    public StaffInvitationState getState() {
        return state;
    }
    /**
     * Performs the getGeneration operation.
     * This implementation preserves the contract for subclasses.
     * @return the operation result
     */
    public int getGeneration() {
        return generation;
    }
    /**
     * Performs the getTokenHash operation.
     * This implementation preserves the contract for subclasses.
     * @return the operation result
     */
    public String getTokenHash() {
        return tokenHash;
    }
    /**
     * Performs the getExpiresAt operation.
     * This implementation preserves the contract for subclasses.
     * @return the operation result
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
