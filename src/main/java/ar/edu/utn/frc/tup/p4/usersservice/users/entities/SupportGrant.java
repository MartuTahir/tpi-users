package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A revocable, time-limited platform user's access to one organization. */
// Checkstyle requires a @param tag for each factory argument, exceeding PMD's Javadoc size cap.
@SuppressWarnings("PMD.CommentSize")
@Entity
@Table(name = "support_grants")
public class SupportGrant {

    /** Maximum SQL length of a UUID representation. */
    private static final String UUID_COLUMN = "CHAR(36)";
    /** Maximum required reason length stored in the grant. */
    private static final int MAX_REASON_LENGTH = 1000;
    /** Maximum lifetime supported for one grant. */
    private static final Duration MAXIMUM_LIFETIME = Duration.ofHours(8);

    /** Grant identifier. */
    @Id
    @Column(name = "id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID id;

    /** Platform account receiving the temporary access. */
    @Column(name = "platform_user_id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID platformUserId;

    /** Organization the platform account may access. */
    @Column(name = "organization_id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID organizationId;

    /** Required operational reason recorded for audit. */
    @Column(name = "reason", nullable = false, length = MAX_REASON_LENGTH)
    private String reason;

    /** Platform account that created the grant. */
    @Column(name = "created_by_user_id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID createdByUserId;

    /** Creation instant. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Grant expiry instant. */
    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    /** Platform account that revoked the grant, if any. */
    @Column(name = "revoked_by_user_id", columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID revokedByUserId;

    /** Revocation instant, if revoked. */
    @Column(name = "revoked_at")
    private Instant revokedAt;

    /** Identifier of the current support session, if issued. */
    @Column(name = "support_session_id", columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID supportSessionId;

    /** Expiry instant of the current support session. */
    @Column(name = "support_session_until")
    private Instant supportSessionUntil;

    /** Required by JPA. */
    protected SupportGrant() {
        // JPA uses this constructor to hydrate the persisted entity.
    }

    /**
     * Creates a support grant with an expiry no more than eight hours away.
     *
     * @param platformUserId platform person receiving the access
     * @param organizationId organization the person may access
     * @param reason required audit reason
     * @param createdByUserId platform person who created the grant
     * @param now creation instant
     * @param expiresAt grant expiry instant
     * @return a new, unpersisted grant
     */
    public static SupportGrant create(UUID platformUserId, UUID organizationId, String reason,
                                      UUID createdByUserId, Instant now, Instant expiresAt) {
        Objects.requireNonNull(platformUserId, "platformUserId is required");
        Objects.requireNonNull(organizationId, "organizationId is required");
        Objects.requireNonNull(createdByUserId, "createdByUserId is required");
        Objects.requireNonNull(now, "now is required");
        Objects.requireNonNull(expiresAt, "expiresAt is required");
        if (reason == null || reason.isBlank() || reason.trim().length() > MAX_REASON_LENGTH) {
            throw new IllegalArgumentException("A support grant reason is required.");
        }
        Duration lifetime = Duration.between(now, expiresAt);
        if (lifetime.isNegative() || lifetime.isZero() || lifetime.compareTo(MAXIMUM_LIFETIME) > 0) {
            throw new IllegalArgumentException("A support grant must expire within eight hours.");
        }
        SupportGrant grant = new SupportGrant();
        grant.id = UUID.randomUUID();
        grant.platformUserId = platformUserId;
        grant.organizationId = organizationId;
        grant.reason = reason.trim();
        grant.createdByUserId = createdByUserId;
        grant.createdAt = now;
        grant.expiresAt = expiresAt;
        return grant;
    }

    /**
     * Associates the one current browser support session with this grant.
     *
     * @param sessionId identifier of the active support session
     * @param sessionUntil expiry instant of the support session
     */
    public void replaceSession(UUID sessionId, Instant sessionUntil) {
        this.supportSessionId = Objects.requireNonNull(sessionId, "sessionId is required");
        this.supportSessionUntil = Objects.requireNonNull(sessionUntil, "sessionUntil is required");
    }

    /** Clears this grant's current browser session only when the SID matches.
     * @param sessionId session identifier being ended
     * @return true when this grant owned that current session
     */
    @SuppressWarnings("PMD.NullAssignment")
    public boolean clearSession(UUID sessionId) {
        if (supportSessionId == null || !supportSessionId.equals(sessionId)) {
            return false;
        }
        supportSessionId = null;
        supportSessionUntil = null;
        return true;
    }

    /** Revokes this grant once and clears its active support session.
     * @param actorUserId platform account revoking the grant
     * @param now revocation instant
     * @return true when this call performed the revocation
     */
    // Revocation must clear the paired current-session identifiers atomically.
    @SuppressWarnings("PMD.NullAssignment")
    public boolean revoke(UUID actorUserId, Instant now) {
        if (revokedAt != null) {
            return false;
        }
        this.revokedByUserId = Objects.requireNonNull(actorUserId, "actorUserId is required");
        this.revokedAt = Objects.requireNonNull(now, "now is required");
        this.supportSessionId = null;
        this.supportSessionUntil = null;
        return true;
    }

    /**
     * Checks whether the grant is active at the supplied instant.
     *
     * @param instant instant used to evaluate expiry
     * @return whether the grant is valid at that instant
     */
    public boolean isActiveAt(Instant instant) {
        return revokedAt == null && expiresAt.isAfter(instant);
    }

    /** @return the grant identifier */
    public final UUID getId() {
        return id;
    }

    /** @return the platform account receiving the temporary access */
    public final UUID getPlatformUserId() {
        return platformUserId;
    }

    /** @return the organization the platform account may access */
    public final UUID getOrganizationId() {
        return organizationId;
    }

    /** @return the required operational reason */
    public final String getReason() {
        return reason;
    }

    /** @return the platform account that created the grant */
    public final UUID getCreatedByUserId() {
        return createdByUserId;
    }

    /** @return the creation instant */
    public final Instant getCreatedAt() {
        return createdAt;
    }

    /** @return the grant expiry instant */
    public final Instant getExpiresAt() {
        return expiresAt;
    }

    /** @return the revoking platform account, or null when not revoked */
    public final UUID getRevokedByUserId() {
        return revokedByUserId;
    }

    /** @return the revocation instant, or null when not revoked */
    public final Instant getRevokedAt() {
        return revokedAt;
    }

    /** @return the current support session identifier, or null when absent */
    public final UUID getSupportSessionId() {
        return supportSessionId;
    }

    /** @return the current support session expiry, or null when absent */
    public final Instant getSupportSessionUntil() {
        return supportSessionUntil;
    }
}
