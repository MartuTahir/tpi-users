package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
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
 * Snapshot of a {@code whitelist_requests} row taken right before one of its
 * updates. Read-only: the audit listener writes these rows, the application
 * never does.
 */
@Entity
@Immutable
@Table(name = "whitelist_requests_audit")
@SuppressWarnings("PMD.AtLeastOneConstructor")
public class WhitelistRequestAudit extends AuditRecord {

    /** Organization scope at the time of the snapshot, or null for platform. */
    @Column(name = "organization_id", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID organizationId;

    /** Email the request is about. */
    @Column(name = "requested_email")
    private String requestedEmail;

    /** User who made the request. */
    @Column(name = "requested_by", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID requestedBy;

    /** Reason given for the request. */
    @Column(name = "reason")
    private String reason;

    /** Status of the request. */
    @Enumerated(EnumType.STRING)
    @Column(name = "status")
    private RequestStatus status;

    /** Deadline of the request in this previous-state snapshot. */
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    /** Admin who resolved the request, if it was resolved. */
    @Column(name = "resolved_by", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID resolvedBy;

    /** Reason for rejecting the request, if it was rejected. */
    @Column(name = "rejection_reason")
    private String rejectionReason;

    /** Instant the request was resolved, if it was. */
    @Column(name = "resolved_at")
    private Instant resolvedAt;

    /**
     * JPA only: audit rows are never created by the application.
     */
    protected WhitelistRequestAudit() {
        // Empty: JPA instantiates entities through this constructor.
    }

    /**
     * Returns the email the request is about.
     *
     * @return the requested email
     */
    public String getRequestedEmail() {
        return requestedEmail;
    }

    /** Returns the organization scope at the time of the snapshot. */
    public UUID getOrganizationId() {
        return organizationId;
    }

    /**
     * Returns the user who made the request.
     *
     * @return the requester id
     */
    public UUID getRequestedBy() {
        return requestedBy;
    }

    /**
     * Returns the reason given for the request.
     *
     * @return the reason
     */
    public String getReason() {
        return reason;
    }

    /**
     * Returns the status of the request.
     *
     * @return the status
     */
    public RequestStatus getStatus() {
        return status;
    }

    /** @return the deadline preserved in this snapshot */
    public Instant getExpiresAt() {
        return expiresAt;
    }

    /**
     * Returns the admin who resolved the request.
     *
     * @return the resolver id, or {@code null} while the request was pending
     */
    public UUID getResolvedBy() {
        return resolvedBy;
    }

    /**
     * Returns the reason for rejecting the request.
     *
     * @return the rejection reason, or {@code null} when it was not rejected
     */
    public String getRejectionReason() {
        return rejectionReason;
    }

    /**
     * Returns when the request was resolved.
     *
     * @return the resolution instant, or {@code null} while it was pending
     */
    public Instant getResolvedAt() {
        return resolvedAt;
    }
}
