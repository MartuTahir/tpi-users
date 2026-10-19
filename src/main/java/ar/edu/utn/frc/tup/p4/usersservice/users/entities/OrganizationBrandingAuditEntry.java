package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationBranding;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/** Append-only record of organization branding changes. */
@Entity
@Table(name = "organization_branding_audit")
@SuppressWarnings("PMD.CommentSize")
public class OrganizationBrandingAuditEntry {

    /** Trace-id column width. */
    private static final int TRACE_ID_LENGTH = 32;

    /** Request-id column width. */
    private static final int REQUEST_ID_LENGTH = 64;

    /** Audit row identifier. */
    @Id
    @Column(name = "id", nullable = false, updatable = false, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID id;

    /** Organization whose branding changed. */
    @Column(name = "organization_id", nullable = false, updatable = false, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID organizationId;

    /** Platform account that changed the branding. */
    @Column(name = "actor_user_id", nullable = false, updatable = false, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID actorUserId;

    /** Branding before the update. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "previous_branding", nullable = false, updatable = false, columnDefinition = "json")
    private OrganizationBranding previousBranding;

    /** Branding after the update. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "next_branding", nullable = false, updatable = false, columnDefinition = "json")
    private OrganizationBranding nextBranding;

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
    protected OrganizationBrandingAuditEntry() {
        // JPA requires a protected no-argument constructor.
    }

    /**
     * Creates an immutable audit row.
     *
     * @param organizationId organization whose branding changed
     * @param actorUserId operator who made the change
     * @param previousBranding branding before the change
     * @param nextBranding branding after the change
     * @param traceId distributed trace identifier
     * @param requestId request identifier
     * @param createdAt audit insertion time
     * @return immutable audit entry
     */
    @SuppressWarnings({"PMD.CommentSize", "PMD.NullAssignment"})
    public static OrganizationBrandingAuditEntry of(UUID organizationId, UUID actorUserId,
                                                    OrganizationBranding previousBranding,
                                                    OrganizationBranding nextBranding,
                                                    String traceId, String requestId, Instant createdAt) {
        OrganizationBrandingAuditEntry entry = new OrganizationBrandingAuditEntry();
        entry.id = UUID.randomUUID();
        entry.organizationId = organizationId;
        entry.actorUserId = actorUserId;
        entry.previousBranding = previousBranding;
        entry.nextBranding = nextBranding;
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

    /** @return the platform account that made the change */
    public UUID getActorUserId() {
        return actorUserId;
    }

    /** @return the branding before the change */
    public OrganizationBranding getPreviousBranding() {
        return previousBranding;
    }

    /** @return the branding after the change */
    public OrganizationBranding getNextBranding() {
        return nextBranding;
    }
}
