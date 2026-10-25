package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.AccessChanged;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** One line of the append-only record of changes to what someone may do. */
// Javadoc kept whole: each @param needs its own line.
@SuppressWarnings("PMD.CommentSize")
@Entity
@Table(name = "permission_audit")
public class PermissionAuditEntry {

    /** SQL type of a UUID column. */
    private static final String UUID_COLUMN = "CHAR(36)";

    /** Longest scope name. */
    private static final int SCOPE_LENGTH = 8;

    /** Longest operation. */
    private static final int OPERATION_LENGTH = 60;

    /** Longest detail. */
    private static final int DETAIL_LENGTH = 120;

    /** Longest trace or request id. */
    private static final int ID_LENGTH = 64;

    /** Entry identifier. */
    @Id
    @Column(name = "id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID id;

    /** Organization concerned, null for the platform. */
    @Column(name = "organization_id", updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID organizationId;

    /** Who made the change, null when the system did. */
    @Column(name = "actor_user_id", updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID actorUserId;

    /** The account changed, for a change to one account. */
    @Column(name = "target_user_id", updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID targetUserId;

    /** The pack changed, for a change to a pack. */
    @Column(name = "pack_id", updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID packId;

    /** USER or PACK. */
    @Column(name = "scope", nullable = false, updatable = false, length = SCOPE_LENGTH)
    private String scope;

    /** What was done. */
    @Column(name = "operation", nullable = false, updatable = false, length = OPERATION_LENGTH)
    private String operation;

    /** The permission code or pack key concerned. */
    @Column(name = "detail", updatable = false, length = DETAIL_LENGTH)
    private String detail;

    /** Version of the account after the change. */
    @Column(name = "version_after", updatable = false)
    private Long versionAfter;

    /** Trace the change belongs to. */
    @Column(name = "trace_id", updatable = false, length = ID_LENGTH)
    private String traceId;

    /** Request the change belongs to. */
    @Column(name = "request_id", updatable = false, length = ID_LENGTH)
    private String requestId;

    /** Instant of the change. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Required by JPA. */
    protected PermissionAuditEntry() {
        // JPA uses this constructor to hydrate the persisted entity.
    }

    /**
     * Creates an entry from a change.
     *
     * @param change what changed
     * @param versionAfter version of the account after the change, or null
     * @param traceId trace the change belongs to, or null
     * @param requestId request the change belongs to, or null
     * @param now instant of the change
     * @return a new, unpersisted entry
     */
    public static PermissionAuditEntry of(AccessChanged change, Long versionAfter, String traceId,
                                          String requestId, Instant now) {
        PermissionAuditEntry entry = new PermissionAuditEntry();
        entry.id = UUID.randomUUID();
        entry.organizationId = change.organizationId();
        entry.actorUserId = change.actorId();
        entry.targetUserId = change.userId();
        entry.packId = change.packId();
        entry.scope = change.scope().name();
        entry.operation = Objects.requireNonNull(change.operation(), "operation is required");
        entry.detail = change.detail();
        entry.versionAfter = versionAfter;
        entry.traceId = traceId;
        entry.requestId = requestId;
        entry.createdAt = Objects.requireNonNull(now, "now is required");
        return entry;
    }

    /**
     * Returns the entry identifier.
     *
     * @return the id
     */
    public UUID getId() {
        return id;
    }

    /**
     * Returns who made the change.
     *
     * @return the actor id, or null when the system did
     */
    public UUID getActorUserId() {
        return actorUserId;
    }

    /**
     * Returns the pack changed.
     *
     * @return the pack id, or null
     */
    public UUID getPackId() {
        return packId;
    }

    /**
     * Returns the permission code or pack key concerned.
     *
     * @return the detail, or null
     */
    public String getDetail() {
        return detail;
    }

    /**
     * Returns the instant of the change.
     *
     * @return the creation instant
     */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /**
     * Returns the account changed.
     *
     * @return the target account id, or null
     */
    public UUID getTargetUserId() {
        return targetUserId;
    }

    /**
     * Returns what was done.
     *
     * @return the operation
     */
    public String getOperation() {
        return operation;
    }

    /**
     * Returns the version after the change.
     *
     * @return the version, or null
     */
    public Long getVersionAfter() {
        return versionAfter;
    }
}
