package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/** Append-only audit record for platform organization operations. */
@Entity
@Table(name = "organization_management_audit")
@SuppressWarnings("PMD.CommentSize")
public class OrganizationManagementAuditEntry {

    /** Maximum action length stored in the audit table. */
    private static final int MAX_ACTION_LENGTH = 32;
    /** Maximum target e-mail length stored in the audit table. */
    private static final int MAX_EMAIL_LENGTH = 255;
    /** Maximum trace identifier length. */
    private static final int MAX_TRACE_ID_LENGTH = 32;
    /** Maximum request identifier length. */
    private static final int MAX_REQUEST_ID_LENGTH = 64;
    /** Shared SQL type for UUID columns. */
    private static final String UUID_COLUMN = "CHAR(36)";

    /** Stable audit row identifier. */
    @Id
    @Column(name = "id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID id;

    /** Organization whose platform lifecycle changed. */
    @Column(name = "organization_id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID organizationId;

    /** Platform actor responsible for the operation. */
    @Column(name = "actor_user_id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID actorUserId;

    /** Stable operation name. */
    @Column(name = "action", nullable = false, updatable = false, length = MAX_ACTION_LENGTH)
    private String action;

    /** E-mail targeted by an initial invitation, if applicable. */
    @Column(name = "target_email", updatable = false, length = MAX_EMAIL_LENGTH)
    private String targetEmail;

    /** Validated trace identifier from the request. */
    @Column(name = "trace_id", updatable = false, length = MAX_TRACE_ID_LENGTH)
    private String traceId;

    /** Validated request identifier from the request. */
    @Column(name = "request_id", updatable = false, length = MAX_REQUEST_ID_LENGTH)
    private String requestId;

    /** Time the operation was recorded. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** JPA hydrates audit entries through this constructor. */
    protected OrganizationManagementAuditEntry() {
        // JPA hydrates audit entries through this constructor.
    }

    /** Creates an audit row with validated request correlation values.
     *
     * @param organizationId organization changed
     * @param actorUserId platform account that made the change
     * @param action enumerated operation name
     * @param targetEmail invited address, or null when the action has no email target
     * @param traceId validated W3C trace identifier, or null
     * @param requestId validated request identifier, or null
     * @param now operation time
     * @return a new append-only audit row
     */
    public static OrganizationManagementAuditEntry of(UUID organizationId, UUID actorUserId, Action action,
                                                       String targetEmail, String traceId, String requestId,
                                                       Instant now) {
        OrganizationManagementAuditEntry entry = new OrganizationManagementAuditEntry();
        entry.id = UUID.randomUUID();
        entry.organizationId = require(organizationId, "organizationId");
        entry.actorUserId = require(actorUserId, "actorUserId");
        entry.action = require(action, "action").name();
        entry.targetEmail = targetEmail;
        if (validTraceId(traceId)) {
            entry.traceId = traceId;
        }
        if (validRequestId(requestId)) {
            entry.requestId = requestId;
        }
        entry.createdAt = require(now, "now");
        return entry;
    }

    private static boolean validTraceId(String value) {
        return value != null && value.matches("[0-9a-f]{32}") && !value.matches("0{32}");
    }

    private static boolean validRequestId(String value) {
        return value != null && value.matches("[A-Za-z0-9._-]{1,64}");
    }

    private static <T> T require(T value, String name) {
        if (value == null) {
            throw new IllegalArgumentException(name + " is required");
        }
        return value;
    }

    /** Actions recorded for the platform organization workflow. */
    public enum Action {
        /** The platform created or recovered an organization's initial provisioning. */
        ORGANIZATION_CREATED,
        /** An invitation was queued for the first organization administrator. */
        INITIAL_ADMIN_INVITED,
        /** The organization was suspended. */
        SUSPENDED,
        /** The organization was reactivated. */
        REACTIVATED
    }

    /** @return the organization changed */
    public UUID getOrganizationId() {
        return organizationId;
    }

    /** @return the platform account that made the change */
    public UUID getActorUserId() {
        return actorUserId;
    }

    /** @return the operation name */
    public String getAction() {
        return action;
    }

    /** @return the invited address, or null */
    public String getTargetEmail() {
        return targetEmail;
    }
}
