package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/** Append-only record of a change of the maximum of trusted devices of an organization. */
@Entity
@Table(name = "organization_trusted_devices_audit")
@SuppressWarnings("PMD.CommentSize")
public class OrganizationTrustedDevicesAuditEntry {

    /** Trace-id column width. */
    private static final int TRACE_ID_LENGTH = 32;

    /** Request-id column width. */
    private static final int REQUEST_ID_LENGTH = 64;

    /** Audit row identifier. */
    @Id
    @Column(name = "id", nullable = false, updatable = false, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID id;

    /** Organization whose maximum changed. */
    @Column(name = "organization_id", nullable = false, updatable = false, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID organizationId;

    /** Account that changed it: the organization administrator or a platform operator. */
    @Column(name = "actor_user_id", nullable = false, updatable = false, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID actorUserId;

    /** The organization's own value before the change, or null when it followed the platform. */
    @Column(name = "previous_max", updatable = false)
    private Integer previousMax;

    /** The value set by the change. */
    @Column(name = "next_max", nullable = false, updatable = false)
    private int nextMax;

    /** Distributed trace identifier, when valid. */
    @Column(name = "trace_id", updatable = false, length = TRACE_ID_LENGTH)
    private String traceId;

    /** Request identifier, when valid. */
    @Column(name = "request_id", updatable = false, length = REQUEST_ID_LENGTH)
    private String requestId;

    /** Audit insertion time. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** JPA constructor. */
    protected OrganizationTrustedDevicesAuditEntry() {
        // JPA requires a protected no-argument constructor.
    }

    /**
     * Creates an immutable audit row.
     *
     * @param organizationId organization whose maximum changed
     * @param actorUserId account that made the change
     * @param previousMax the organization's own value before, or null
     * @param nextMax the value after
     * @param traceId distributed trace identifier
     * @param requestId request identifier
     * @param createdAt audit insertion time
     * @return immutable audit entry
     */
    @SuppressWarnings({"PMD.CommentSize", "PMD.NullAssignment", "PMD.ExcessiveParameterList"})
    public static OrganizationTrustedDevicesAuditEntry of(UUID organizationId, UUID actorUserId,
                                                          Integer previousMax, int nextMax,
                                                          String traceId, String requestId,
                                                          Instant createdAt) {
        OrganizationTrustedDevicesAuditEntry entry = new OrganizationTrustedDevicesAuditEntry();
        entry.id = UUID.randomUUID();
        entry.organizationId = organizationId;
        entry.actorUserId = actorUserId;
        entry.previousMax = previousMax;
        entry.nextMax = nextMax;
        entry.traceId = traceId != null && traceId.matches("[0-9a-f]{32}") && !traceId.matches("0{32}")
                ? traceId : null;
        entry.requestId = requestId != null && requestId.matches("[A-Za-z0-9._-]{1,64}") ? requestId : null;
        entry.createdAt = createdAt;
        return entry;
    }

    /** @return the organization changed */
    public UUID getOrganizationId() {
        return organizationId;
    }

    /** @return the account that made the change */
    public UUID getActorUserId() {
        return actorUserId;
    }

    /** @return the organization's own value before the change, or null */
    public Integer getPreviousMax() {
        return previousMax;
    }

    /** @return the value after the change */
    public int getNextMax() {
        return nextMax;
    }
}
