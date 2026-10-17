package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.slf4j.MDC;

import java.time.Instant;
import java.util.UUID;

/** Append-only audit record for support grant creation, use, and revocation. */
// Checkstyle requires @param and @return tags, exceeding PMD's Javadoc size cap for the factory.
@SuppressWarnings("PMD.CommentSize")
@Entity
@Table(name = "support_grant_audit")
public class SupportGrantAudit {

    /** SQL representation shared by persisted UUID fields. */
    private static final String UUID_COLUMN = "CHAR(36)";
    /** Maximum W3C trace identifier length. */
    private static final int TRACE_ID_LENGTH = 32;
    /** Maximum request identifier length. */
    private static final int REQUEST_ID_LENGTH = 64;
    /** Maximum audit action name length. */
    private static final int ACTION_LENGTH = 16;

    /** Audit row identifier. */
    @Id
    @Column(name = "id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID id;

    /** Grant whose lifecycle action is recorded. */
    @Column(name = "support_grant_id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID supportGrantId;

    /** Organization owning the grant. */
    @Column(name = "organization_id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID organizationId;

    /** User who performed the action. */
    @Column(name = "actor_user_id", nullable = false, updatable = false, columnDefinition = UUID_COLUMN)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID actorUserId;

    /** Lifecycle action recorded by this row. */
    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, updatable = false, length = ACTION_LENGTH)
    private SupportGrantAuditAction action;

    /** Time when the lifecycle action occurred. */
    @Column(name = "recorded_at", nullable = false, updatable = false)
    private Instant recordedAt;

    /** W3C trace identifier of the request, if available. */
    @Column(name = "trace_id", updatable = false, length = TRACE_ID_LENGTH)
    private String traceId;

    /** Request identifier of the action, if available. */
    @Column(name = "request_id", updatable = false, length = REQUEST_ID_LENGTH)
    private String requestId;

    /** Required by JPA. */
    protected SupportGrantAudit() {
        // JPA uses this constructor to hydrate the persisted entity.
    }

    /**
     * Creates an immutable audit row using the current request context.
     *
     * @param grantId support grant associated with the action
     * @param organizationId organization owning the grant
     * @param actorId user who performed the action
     * @param action lifecycle action to record
     * @param now action instant
     * @return an unpersisted audit record
     */
    public static SupportGrantAudit record(UUID grantId, UUID organizationId, UUID actorId,
                                           SupportGrantAuditAction action, Instant now) {
        SupportGrantAudit audit = new SupportGrantAudit();
        audit.id = UUID.randomUUID();
        audit.supportGrantId = grantId;
        audit.organizationId = organizationId;
        audit.actorUserId = actorId;
        audit.action = action;
        audit.recordedAt = now;
        audit.traceId = validatedTraceId(MDC.get("traceId"));
        audit.requestId = validatedRequestId(MDC.get("requestId"));
        return audit;
    }

    private static String validatedTraceId(String value) {
        return value != null && value.matches("[0-9a-f]{32}") && !value.matches("0{32}") ? value : null;
    }

    private static String validatedRequestId(String value) {
        return value != null && value.matches("[A-Za-z0-9._-]{1,64}") ? value : null;
    }

    /** @return the audit row identifier */
    public final UUID getId() {
        return id;
    }

    /** @return the associated grant identifier */
    public final UUID getSupportGrantId() {
        return supportGrantId;
    }

    /** @return the organization owning the grant */
    public final UUID getOrganizationId() {
        return organizationId;
    }

    /** @return the user who performed the action */
    public final UUID getActorUserId() {
        return actorUserId;
    }

    /** @return the recorded lifecycle action */
    public final SupportGrantAuditAction getAction() {
        return action;
    }

    /** @return the lifecycle action instant */
    public final Instant getRecordedAt() {
        return recordedAt;
    }

    /** @return the W3C trace identifier, or null when unavailable */
    public final String getTraceId() {
        return traceId;
    }

    /** @return the request identifier, or null when unavailable */
    public final String getRequestId() {
        return requestId;
    }
}
