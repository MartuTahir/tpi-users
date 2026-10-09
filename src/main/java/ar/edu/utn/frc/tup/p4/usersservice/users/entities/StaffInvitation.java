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
import java.util.Locale;
import java.util.UUID;

@Entity
@Table(name = "staff_invitations")
@AuditedTable
public class StaffInvitation extends BaseAuditableEntity {
    @Column(name = "whitelist_entry_id", nullable = false, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID whitelistEntryId;

    @Column(nullable = false, length = 20)
    private String purpose = "STAFF";

    @Column(nullable = false, length = 255)
    private String email;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role;

    @Column(name = "inviter_id", nullable = false, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID inviterId;

    @Column(name = "request_id", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID requestId;

    @Column(name = "user_id", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private StaffInvitationState state;

    @Column(nullable = false)
    private int generation;

    @AuditExclude
    @Column(name = "token_hash", nullable = false, unique = true, length = 43, columnDefinition = "CHAR(43)")
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "accepted_at")
    private Instant acceptedAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected StaffInvitation() { }

    public static StaffInvitation create(UUID whitelistEntryId, String email, Role role, UUID inviterId,
                                         UUID requestId, UUID userId, String tokenHash, int generation,
                                         Instant expiresAt) {
        if (tokenHash == null || tokenHash.length() != 43 || generation < 1 || expiresAt == null) {
            throw new IllegalArgumentException("Staff invitation token hash, generation, and expiry are required.");
        }
        StaffInvitation invitation = new StaffInvitation();
        invitation.setId(UUID.randomUUID());
        invitation.whitelistEntryId = whitelistEntryId;
        invitation.email = email.trim().toLowerCase(Locale.ROOT);
        invitation.role = role;
        invitation.inviterId = inviterId;
        invitation.requestId = requestId;
        invitation.userId = userId;
        invitation.state = StaffInvitationState.ISSUED;
        invitation.generation = generation;
        invitation.tokenHash = tokenHash;
        invitation.expiresAt = expiresAt;
        Instant now = Instant.now();
        invitation.setCreatedAt(now);
        invitation.setUpdatedAt(now);
        return invitation;
    }

    public void markRevoked(Instant now) {
        if (isLive()) {
            state = StaffInvitationState.REVOKED;
            revokedAt = now;
            setUpdatedAt(now);
        }
    }

    public void rotateToken(String nextHash, Instant nextExpiry) {
        if (!isLive() || nextHash == null || nextHash.length() != 43 || nextExpiry == null) {
            throw new IllegalStateException("Only a live invitation can be resent.");
        }
        tokenHash = nextHash;
        generation++;
        expiresAt = nextExpiry;
        state = StaffInvitationState.ISSUED;
        setUpdatedAt(Instant.now());
    }

    public void markConsumed(Instant now) {
        if (!isLive()) {
            throw new IllegalStateException("Only a live invitation can be consumed.");
        }
        state = StaffInvitationState.VERIFIED;
        acceptedAt = now;
        setUpdatedAt(now);
    }

    public void markExpired(Instant now) {
        if (isLive()) {
            state = StaffInvitationState.EXPIRED;
            setUpdatedAt(now);
        }
    }

    public void markSuperseded(Instant now) {
        if (isLive()) {
            state = StaffInvitationState.SUPERSEDED;
            acceptedAt = now;
            setUpdatedAt(now);
        }
    }

    public void associateUser(UUID existingUserId) {
        userId = existingUserId;
        setUpdatedAt(Instant.now());
    }

    public void markOtpPending() {
        if (!isLive()) {
            throw new IllegalStateException("Only a live invitation can enter OTP_PENDING.");
        }
        state = StaffInvitationState.OTP_PENDING;
        setUpdatedAt(Instant.now());
    }

    public boolean isLive() {
        return state == StaffInvitationState.ISSUED || state == StaffInvitationState.REGISTERING
                || state == StaffInvitationState.OTP_PENDING;
    }

    public UUID getWhitelistEntryId() { return whitelistEntryId; }
    public String getEmail() { return email; }
    public Role getRole() { return role; }
    public UUID getInviterId() { return inviterId; }
    public UUID getRequestId() { return requestId; }
    public UUID getUserId() { return userId; }
    public StaffInvitationState getState() { return state; }
    public int getGeneration() { return generation; }
    public String getTokenHash() { return tokenHash; }
    public Instant getExpiresAt() { return expiresAt; }
}
