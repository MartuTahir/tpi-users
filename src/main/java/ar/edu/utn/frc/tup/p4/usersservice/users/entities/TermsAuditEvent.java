package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.BaseSoftDeletableEntity;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsAuditActorType;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsAuditAction;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One row of the terms audit log. Append-only, and meant to stay that way: there is no setter, no
 * update method and no delete path anywhere, so what was written is what admins read back.
 */
@Entity
@Table(name = "terms_audit_log")
@SuppressWarnings("PMD.CommentSize")
public class TermsAuditEvent extends BaseSoftDeletableEntity {

    /** Longest {@code details} text kept; a longer one is cut. */
    public static final int DETAILS_MAX_LENGTH = 500;

    /** When it happened. */
    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    /** What happened. */
    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, updatable = false)
    private TermsAuditAction action;

    /** Who did it: an admin, a person, or the platform. */
    @Enumerated(EnumType.STRING)
    @Column(name = "actor_type", nullable = false, updatable = false)
    private TermsAuditActorType actorType;

    /** The account that did it, or {@code null} when it was the platform. */
    @Column(name = "actor_user_id", columnDefinition = "CHAR(36)", updatable = false)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID actorUserId;

    /** The account the event is about, for acceptances. */
    @Column(name = "target_user_id", columnDefinition = "CHAR(36)", updatable = false)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID targetUserId;

    /** The version the event is about, when there is one. */
    @Column(name = "version_id", columnDefinition = "CHAR(36)", updatable = false)
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID versionId;

    /** The code of that version at the time; a draft has none. */
    @Column(name = "version_code", updatable = false)
    private String versionCode;

    /** Short free text with what the action carried (dates, the way it came about). */
    @Column(name = "details", updatable = false, length = DETAILS_MAX_LENGTH)
    private String details;

    /** JPA only: rows are created through {@link #of}. */
    protected TermsAuditEvent() {
        // Empty: JPA instantiates entities through this constructor.
    }

    /**
     * @param action what happened
     * @param actorType who did it
     * @param actorUserId the account that did it, or {@code null} for the platform
     * @param targetUserId the account the event is about, or {@code null}
     * @param subject the version the event is about and the code it is known by
     * @param details what the action carried, or {@code null}
     * @param occurredAt when it happened
     * @return the new row, not yet persisted
     */
    // One @param per fact of the event exceeds PMD's CommentSize cap.
    @SuppressWarnings("PMD.CommentSize")
    public static TermsAuditEvent of(TermsAuditAction action, TermsAuditActorType actorType, UUID actorUserId,
                                     UUID targetUserId, Subject subject, String details, Instant occurredAt) {
        TermsAuditEvent e = new TermsAuditEvent();
        e.setId(UUID.randomUUID());
        e.action = Objects.requireNonNull(action, "action is required");
        e.actorType = Objects.requireNonNull(actorType, "actorType is required");
        e.actorUserId = actorUserId;
        e.targetUserId = targetUserId;
        e.versionId = subject.versionId();
        e.versionCode = subject.versionCode();
        e.details = details == null || details.length() <= DETAILS_MAX_LENGTH
                ? details : details.substring(0, DETAILS_MAX_LENGTH);
        e.occurredAt = Objects.requireNonNull(occurredAt, "occurredAt is required");
        Instant now = Instant.now();
        e.setCreatedAt(now);
        e.setUpdatedAt(now);
        return e;
    }

    /**
     * The version an audit row is about.
     *
     * @param versionId the version's id, or {@code null}
     * @param versionCode the code it is known by, or {@code null} while it is a draft
     */
    public record Subject(UUID versionId, String versionCode) {
        /** Nothing in particular: an event that is not about a version. */
        public static final Subject NONE = new Subject(null, null);
    }

    /** @return when it happened */
    public Instant getOccurredAt() {
        return occurredAt;
    }

    /** @return what happened */
    public TermsAuditAction getAction() {
        return action;
    }

    /** @return who did it */
    public TermsAuditActorType getActorType() {
        return actorType;
    }

    /** @return the account that did it, or {@code null} for the platform */
    public UUID getActorUserId() {
        return actorUserId;
    }

    /** @return the account the event is about, or {@code null} */
    public UUID getTargetUserId() {
        return targetUserId;
    }

    /** @return the version the event is about, or {@code null} */
    public UUID getVersionId() {
        return versionId;
    }

    /** @return the code of that version at the time, or {@code null} */
    public String getVersionCode() {
        return versionCode;
    }

    /** @return what the action carried, or {@code null} */
    public String getDetails() {
        return details;
    }
}
