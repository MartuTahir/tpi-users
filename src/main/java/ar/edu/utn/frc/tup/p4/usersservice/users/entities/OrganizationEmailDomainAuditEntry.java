package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Append-only record of organization email-domain policy changes. */
@Entity
@Table(name = "organization_email_domain_audit")
@SuppressWarnings("PMD.CommentSize")
public class OrganizationEmailDomainAuditEntry {

    /** Trace-id column width. */
    private static final int TRACE_ID_LENGTH = 32;

    /** Request-id column width. */
    private static final int REQUEST_ID_LENGTH = 64;

    /** Audit row identifier. */
    @Id
    @Column(name = "id", nullable = false, updatable = false, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID id;

    /** Organization whose domain policy changed. */
    @Column(name = "organization_id", nullable = false, updatable = false, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID organizationId;

    /** Operator account that changed the policy. */
    @Column(name = "actor_user_id", nullable = false, updatable = false, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID actorUserId;

    /** Complete domain list before the update. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "previous_domains", nullable = false, updatable = false, columnDefinition = "json")
    private List<String> previousDomains;

    /** Complete domain list after the update. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "next_domains", nullable = false, updatable = false, columnDefinition = "json")
    private List<String> nextDomains;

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
    protected OrganizationEmailDomainAuditEntry() {
        // JPA requires a protected no-argument constructor.
    }

    /**
     * Creates an immutable audit row.
     *
     * @param organizationId organization whose policy changed
     * @param actorUserId operator account that made the change
     * @param previousDomains complete previous domain list
     * @param nextDomains complete replacement domain list
     * @param traceId distributed trace identifier
     * @param requestId request identifier
     * @param createdAt audit insertion time
     * @return immutable audit entry
     */
    @SuppressWarnings({"PMD.CommentSize", "PMD.NullAssignment"})
    public static OrganizationEmailDomainAuditEntry of(UUID organizationId, UUID actorUserId,
                                                        List<String> previousDomains, List<String> nextDomains,
                                                        String traceId, String requestId, Instant createdAt) {
        OrganizationEmailDomainAuditEntry entry = new OrganizationEmailDomainAuditEntry();
        entry.id = UUID.randomUUID();
        entry.organizationId = organizationId;
        entry.actorUserId = actorUserId;
        entry.previousDomains = List.copyOf(previousDomains);
        entry.nextDomains = List.copyOf(nextDomains);
        entry.traceId = validTraceId(traceId) ? traceId : null;
        entry.requestId = validRequestId(requestId) ? requestId : null;
        entry.createdAt = createdAt;
        return entry;
    }

    private static boolean validTraceId(String value) {
        return value != null && value.matches("[0-9a-f]{32}") && !value.matches("0{32}");
    }

    private static boolean validRequestId(String value) {
        return value != null && value.matches("[A-Za-z0-9._-]{1,64}");
    }
}
