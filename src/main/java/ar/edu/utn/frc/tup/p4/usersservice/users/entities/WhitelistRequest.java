package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.AuditedTable;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.BaseAuditableEntity;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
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
 * Whitelist request created by a professor to authorize an email.
 */
@Entity
@Table(name = "whitelist_requests")
@AuditedTable
@SuppressWarnings("PMD.CommentSize") // Factory tags document platform and organization scope.
public class WhitelistRequest extends BaseAuditableEntity {

    /** Email address requested to be added to the whitelist. */
    @Column(name = "requested_email")
    private String requestedEmail;

    /** Organization context for this request, or null for platform setup. */
    @Column(name = "organization_id", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID organizationId;

    /** Identifier of the professor who submitted the request. */
    @Column(name = "requested_by", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID requestedBy;

    /** Reason provided for the request. */
    @Column(name = "reason")
    private String reason;

    /** Current status of the request. */
    @Enumerated(EnumType.STRING)
    @Column(name = "status")
    private RequestStatus status;

    /** Authoritative deadline, fixed when the request is created. */
    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    /** Identifier of the administrator who resolved the request. */
    @Column(name = "resolved_by", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID resolvedBy;

    /** Justification text if the request was rejected. */
    @Column(name = "rejection_reason")
    private String rejectionReason;

    /** Timestamp when the request was resolved. */
    @Column(name = "resolved_at")
    private Instant resolvedAt;

    /**
 * JPA default constructor.
 */
    protected WhitelistRequest() {
        // JPA required empty constructor.
    }

    /**
 * @param email requested email address
 * @param requestedBy user id requesting the whitelist entry
 * @param reason justification for the request
 * @param createdAt creation instant supplied by the application clock
 * @param expirationAt calculated expiration deadline
 * @return newly initialized whitelist request
 */
    public static WhitelistRequest create(String email, UUID requestedBy, String reason,
                                         Instant createdAt, Instant expirationAt) {
        return createForOrganization(null, email, requestedBy, reason, createdAt, expirationAt);
    }

    /**
 * Creates a pending request in the supplied organization.
     * @param organizationId the organization identifier, or null for platform scope.
     * @param email the requested email address.
     * @param requestedBy the identifier of the requesting account.
     * @param reason the request reason.
     * @param createdAt creation instant supplied by the application clock.
     * @param expirationAt calculated expiration deadline.
     * @return the new pending whitelist request.
 */
    public static WhitelistRequest createForOrganization(UUID organizationId, String email, UUID requestedBy,
                                                         String reason, Instant createdAt, Instant expirationAt) {
        if (createdAt == null || expirationAt == null || !expirationAt.isAfter(createdAt)) {
            throw new IllegalArgumentException("The expiration deadline must follow creation.");
        }
        WhitelistRequest r = new WhitelistRequest();
        r.setId(UUID.randomUUID());
        r.organizationId = organizationId;
        r.requestedEmail = email.toLowerCase(Locale.ROOT);
        r.requestedBy = requestedBy;
        r.reason = reason;
        r.status = RequestStatus.PENDING;
        r.expiresAt = expirationAt;
        r.setCreatedAt(createdAt);
        r.setUpdatedAt(createdAt);
        return r;
    }

    /**
 * Approves the whitelist request.
 * Subclasses that override must still update status and resolved timestamps.
 *
 * @param admin user id of the resolving administrator
 */
    public void approve(UUID admin) {
        requirePending();
        this.status = RequestStatus.APPROVED;
        this.resolvedBy = admin;
        this.resolvedAt = Instant.now();
    }

    /**
 * Rejects the whitelist request with an explicit reason.
 * Subclasses that override must still update status and resolved timestamps.
 *
 * @param admin user id of the resolving administrator
 * @param reasonText explanation for the rejection
 */
    public void reject(UUID admin, String reasonText) {
        requirePending();
        if (reasonText == null || reasonText.isBlank()) {
            throw new IllegalArgumentException("A rejection reason is required");
        }
        this.status = RequestStatus.REJECTED;
        this.resolvedBy = admin;
        this.rejectionReason = reasonText;
        this.resolvedAt = Instant.now();
    }

    private void requirePending() {
        if (this.status != RequestStatus.PENDING) {
            throw new IllegalStateException("The request has already been resolved: " + this.status);
        }
    }

    /**
 * Reports whether the authoritative deadline has elapsed.
 * @param now instant supplied by the application clock
 * @return true at or after the deadline
 */
    public boolean isDue(Instant now) {
        return !expiresAt.isAfter(now);
    }

    /**
 * Expires only a pending request whose deadline has elapsed.
 * @param now instant supplied by the application clock
 */
    public void expire(Instant now) {
        requirePending();
        if (!isDue(now)) {
            throw new IllegalStateException("The request has not reached its expiration deadline.");
        }
        this.status = RequestStatus.EXPIRED;
    }

    /** @return the immutable expiration deadline */
    public Instant getExpiresAt() {
        return expiresAt;
    }

    /** @return persisted approval or rejection time, otherwise null */
    public Instant getResolvedAt() {
        return resolvedAt;
    }

    /**
 * Returns the requested email address.
 *
 * @return the requested email
 */
    public String getRequestedEmail() {
        return requestedEmail;
    }

    /**
 * Returns the owning organization, or null for a platform request.
 * @return the owning organization identifier, or null for a platform request
 */
    public UUID getOrganizationId() {
        return organizationId;
    }

    /**
 * Returns the identifier of the requesting user.
 *
 * @return the requesting user id
 */
    public UUID getRequestedBy() {
        return requestedBy;
    }

    /**
 * Returns the justification reason for the request.
 *
 * @return the reason
 */
    public String getReason() {
        return reason;
    }

    /**
 * Returns the current resolution status.
 *
 * @return the request status
 */
    public RequestStatus getStatus() {
        return status;
    }

    /**
 * Returns the rejection reason, if rejected.
 *
 * @return the rejection reason
 */
    public String getRejectionReason() {
        return rejectionReason;
    }

    /**
     * Returns the administrator who resolved the request.
     *
     * @return the administrator id, or {@code null} while it is pending
     */
    public UUID getResolvedBy() {
        return resolvedBy;
    }
}
