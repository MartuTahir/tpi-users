package ar.edu.utn.frc.tup.p4.usersservice.shared.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Version;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * Base of every audited entity: id, creation and last-update audit columns,
 * and the optimistic-lock version. Factories set the id and initial timestamps;
 * {@link AuditHibernateListener} stamps the audit columns of audited tables.
 */
@MappedSuperclass
@SuppressWarnings({"PMD.AbstractClassWithoutAbstractMethod", "PMD.AtLeastOneConstructor"})
public abstract class BaseAuditableEntity {

    /** Column length of the service names in the audit columns. */
    private static final int SERVICE_NAME_LENGTH = 100;

    /** Column length of the trace ids in the audit columns. */
    private static final int TRACE_ID_LENGTH = 32;

    /** Primary key, stored as CHAR(36). */
    @Id
    @Column(name = "id", nullable = false, updatable = false, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID id;

    /** Instant the row was created. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** User who created the row, if any. */
    @Column(name = "created_user", updatable = false, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID createdUser;

    /** Service that created the row, if any. */
    @Column(name = "created_service", updatable = false, length = SERVICE_NAME_LENGTH)
    private String createdService;

    /** Trace id of the request that created the row. */
    @Column(name = "created_trace_id", updatable = false, length = TRACE_ID_LENGTH)
    private String createdTraceId;

    /** Instant of the last update. */
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** User who last updated the row, if any. */
    @Column(name = "last_updated_user", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID lastUpdatedUser;

    /** Service that last updated the row, if any. */
    @Column(name = "last_updated_service", length = SERVICE_NAME_LENGTH)
    private String lastUpdatedService;

    /** Trace id of the request that last updated the row. */
    @Column(name = "last_updated_trace_id", length = TRACE_ID_LENGTH)
    private String lastUpdatedTraceId;

    /** Optimistic-lock version. */
    @Version
    @Column(name = "lock_version", nullable = false)
    private long lockVersion;

    /**
     * Returns the primary key.
     *
     * @return the entity id
     */
    public UUID getId() {
        return id;
    }

    /**
     * Returns the creation instant.
     *
     * @return when the row was created
     */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /**
     * Returns the user who created the row.
     *
     * @return the creating user, or {@code null}
     */
    public UUID getCreatedUser() {
        return createdUser;
    }

    /**
     * Returns the service that created the row.
     *
     * @return the creating service, or {@code null}
     */
    public String getCreatedService() {
        return createdService;
    }

    /**
     * Returns the trace id of the creating request.
     *
     * @return the creation trace id
     */
    public String getCreatedTraceId() {
        return createdTraceId;
    }

    /**
     * Returns the last update instant.
     *
     * @return when the row was last updated
     */
    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /**
     * Returns the user who last updated the row.
     *
     * @return the last updating user, or {@code null}
     */
    public UUID getLastUpdatedUser() {
        return lastUpdatedUser;
    }

    /**
     * Returns the service that last updated the row.
     *
     * @return the last updating service, or {@code null}
     */
    public String getLastUpdatedService() {
        return lastUpdatedService;
    }

    /**
     * Returns the trace id of the last updating request.
     *
     * @return the last update trace id
     */
    public String getLastUpdatedTraceId() {
        return lastUpdatedTraceId;
    }

    /**
     * Returns the optimistic-lock version.
     *
     * @return the lock version
     */
    public long getLockVersion() {
        return lockVersion;
    }

    /**
     * Sets the primary key.
     *
     * @param newId the entity id
     */
    protected void setId(UUID newId) {
        this.id = newId;
    }

    /**
     * Sets the creation instant.
     *
     * @param newCreatedAt when the row was created
     */
    protected void setCreatedAt(Instant newCreatedAt) {
        this.createdAt = newCreatedAt;
    }

    /**
     * Sets the last update instant.
     *
     * @param newUpdatedAt when the row was last updated
     */
    protected void setUpdatedAt(Instant newUpdatedAt) {
        this.updatedAt = newUpdatedAt;
    }

    final void initializeAuditFields(
            Instant now,
            UUID actorUser,
            String actorService,
            String traceId) {
        this.createdAt = now;
        this.createdUser = actorUser;
        this.createdService = actorService;
        this.createdTraceId = traceId;
        this.updatedAt = now;
        this.lastUpdatedUser = actorUser;
        this.lastUpdatedService = actorService;
        this.lastUpdatedTraceId = traceId;
        this.lockVersion = 0;
    }

    final void updateAuditFields(
            Instant now,
            UUID actorUser,
            String actorService,
            String traceId) {
        this.updatedAt = now;
        this.lastUpdatedUser = actorUser;
        this.lastUpdatedService = actorService;
        this.lastUpdatedTraceId = traceId;
    }
}
