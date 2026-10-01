package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import jakarta.persistence.Column;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * Columns shared by every {@code *_audit} table. Each row is the state an
 * audited entity had right before one of its updates, identified by its
 * history {@code version}. Read-only: only the audit listener writes these
 * rows, so the mapping has no setters and the subclasses are immutable.
 */
@MappedSuperclass
@SuppressWarnings({"PMD.AbstractClassWithoutAbstractMethod", "PMD.AtLeastOneConstructor"})
public abstract class AuditRecord {

    /** Column length of the service names in the audit columns. */
    private static final int SERVICE_NAME_LENGTH = 100;

    /** Column length of the trace ids in the audit columns. */
    private static final int TRACE_ID_LENGTH = 32;

    /** Position of the row in the history table; orders the snapshots. */
    @Id
    @Column(name = "version", nullable = false)
    private Long version;

    /** Id of the audited entity this snapshot belongs to. */
    @Column(name = "id", nullable = false, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID entityId;

    /** Instant the audited row was created. */
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** User who created the audited row, if any. */
    @Column(name = "created_user", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID createdUser;

    /** Service that created the audited row, if any. */
    @Column(name = "created_service", length = SERVICE_NAME_LENGTH)
    private String createdService;

    /** Trace id of the request that created the audited row. */
    @Column(name = "created_trace_id", length = TRACE_ID_LENGTH)
    private String createdTraceId;

    /** Instant of the update that produced this snapshot. */
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** User who made the change captured by this snapshot, if any. */
    @Column(name = "last_updated_user", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID lastUpdatedUser;

    /** Service that made the change captured by this snapshot, if any. */
    @Column(name = "last_updated_service", length = SERVICE_NAME_LENGTH)
    private String lastUpdatedService;

    /** Trace id of the request that made the change captured by this snapshot. */
    @Column(name = "last_updated_trace_id", length = TRACE_ID_LENGTH)
    private String lastUpdatedTraceId;

    /** Optimistic-lock version the audited row had in this snapshot. */
    @Column(name = "lock_version", nullable = false)
    private long lockVersion;

    /**
     * Returns the position of the snapshot in the history table.
     *
     * @return the history version, increasing with every snapshot
     */
    public Long getVersion() {
        return version;
    }

    /**
     * Returns the id of the audited entity.
     *
     * @return the id of the entity this snapshot belongs to
     */
    public UUID getEntityId() {
        return entityId;
    }

    /**
     * Returns when the audited row was created.
     *
     * @return the creation instant
     */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /**
     * Returns the user who created the audited row.
     *
     * @return the creator, or {@code null} when it was not a person
     */
    public UUID getCreatedUser() {
        return createdUser;
    }

    /**
     * Returns the service that created the audited row.
     *
     * @return the creator service, or {@code null} when it was not a service
     */
    public String getCreatedService() {
        return createdService;
    }

    /**
     * Returns the trace id of the request that created the audited row.
     *
     * @return the trace id, or {@code null} when there was none
     */
    public String getCreatedTraceId() {
        return createdTraceId;
    }

    /**
     * Returns the instant recorded in this snapshot as the last update.
     *
     * @return the update instant
     */
    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /**
     * Returns the user who made the change captured by this snapshot.
     *
     * @return the user, or {@code null} when it was not a person
     */
    public UUID getLastUpdatedUser() {
        return lastUpdatedUser;
    }

    /**
     * Returns the service that made the change captured by this snapshot.
     *
     * @return the service, or {@code null} when it was not a service
     */
    public String getLastUpdatedService() {
        return lastUpdatedService;
    }

    /**
     * Returns the trace id of the request that made the change.
     *
     * @return the trace id, or {@code null} when there was none
     */
    public String getLastUpdatedTraceId() {
        return lastUpdatedTraceId;
    }

    /**
     * Returns the optimistic-lock version of the audited row in this snapshot.
     *
     * @return the lock version
     */
    public long getLockVersion() {
        return lockVersion;
    }
}
