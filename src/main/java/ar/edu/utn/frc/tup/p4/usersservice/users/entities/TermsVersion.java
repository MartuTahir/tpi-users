package ar.edu.utn.frc.tup.p4.usersservice.users.entities;

import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.AuditedTable;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.BaseSoftDeletableEntity;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A versioned Terms and Conditions document (DEC-T01/T02/T05/T14). The role
 * content and the change summary live in {@link TermsVersionSection} and
 * {@link TermsVersionSummary}, keyed by this row's id: keeping them as
 * separate tables, rather than a JPA collection on this entity, keeps this
 * entity on a single physical table, which {@code AuditHibernateListener}
 * requires of every {@code @AuditedTable} entity.
 *
 * <p>Deletion is always logical. DEC-T14 forbids it for anything that was
 * ever {@code SCHEDULED} or {@code ACTIVE}; a {@code DRAFT} that is
 * withdrawn is soft-deleted ({@link #deleteDraft(Instant)}) rather than
 * physically removed, so the audited-update path (not the forbidden
 * audited-delete path) is what runs.
 */
// Several lifecycle methods document one @param/@throws per transition rule,
// and the class comment explains the single-table/soft-delete design choice;
// both regularly exceed PMD's 6-line, 80-column CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
@Entity
@Table(name = "terms_versions")
@AuditedTable
public class TermsVersion extends BaseSoftDeletableEntity {

    /** Shared {@link Objects#requireNonNull} message for every {@code now} parameter below. */
    private static final String NOW_REQUIRED = "now is required";

    /** Public, admin-chosen identifier of this version; unique among live rows. */
    @Column(name = "version_code")
    private String versionCode;

    /** Current lifecycle status. */
    @Enumerated(EnumType.STRING)
    @Column(name = "status")
    private TermsVersionStatus status;

    /** When this version became (or will become) ACTIVE. {@code null} while DRAFT. */
    @Column(name = "effective_from")
    private Instant effectiveFrom;

    /**
     * From when an un-accepting user is blocked (DEC-T01). {@code null} means
     * this version never blocks.
     */
    @Column(name = "enforcement_date")
    private Instant enforcementDate;

    /** When this version was retired in favor of a newer one. */
    @Column(name = "retired_at")
    private Instant retiredAt;

    /** When a SCHEDULED run of this version was cancelled back to DRAFT, or {@code null}. */
    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    /**
     * When the activation job published {@code TermsVersionEnforcementReached}
     * for this version's {@code enforcementDate}. {@code null} means never, so
     * the job can fire it exactly once per crossing (DEC-T15).
     */
    @Column(name = "enforcement_notified_at")
    private Instant enforcementNotifiedAt;

    /**
     * JPA only: entities are created through {@link #draft(String)}.
     */
    protected TermsVersion() {
        // Empty: JPA instantiates entities through this constructor.
    }

    /**
     * Creates a new DRAFT. It has no content yet; the caller persists the
     * matching {@link TermsVersionSection}/{@link TermsVersionSummary} rows
     * alongside it.
     *
     * @param versionCode the public identifier, or {@code null}: it can be given when scheduling
     * @return the new draft, not yet persisted
     */
    public static TermsVersion draft(String versionCode) {
        TermsVersion v = new TermsVersion();
        v.setId(UUID.randomUUID());
        v.versionCode = versionCode;
        v.status = TermsVersionStatus.DRAFT;
        Instant now = Instant.now();
        v.setCreatedAt(now);
        v.setUpdatedAt(now);
        return v;
    }

    /**
     * DRAFT -> SCHEDULED. Cross-row invariants (cooldown, at most one
     * SCHEDULED/ACTIVE) are checked by the service under the row lock, not
     * here: a single entity cannot see other rows. Clears {@code cancelledAt}:
     * it describes a run that is no longer the current one (DEC-T24).
     *
     * @param now current instant, used only to validate {@code effectiveFrom}
     * @param newEffectiveFrom when the activation job should promote this version
     * @param newEnforcementDate when it starts blocking non-acceptors, or {@code null} to never block
     * @throws IllegalStateException if this version is not a DRAFT
     * @throws IllegalArgumentException if the dates are not {@code effectiveFrom >= now}
     *         and, when set, {@code enforcementDate >= effectiveFrom}
     */
    @SuppressWarnings("PMD.NullAssignment")
    public void schedule(Instant now, Instant newEffectiveFrom, Instant newEnforcementDate) {
        requireStatus(TermsVersionStatus.DRAFT);
        Objects.requireNonNull(newEffectiveFrom, "effectiveFrom is required");
        if (newEffectiveFrom.isBefore(now)) {
            throw new IllegalArgumentException("effectiveFrom cannot be in the past");
        }
        if (newEnforcementDate != null && newEnforcementDate.isBefore(newEffectiveFrom)) {
            throw new IllegalArgumentException("enforcementDate cannot be before effectiveFrom");
        }
        this.status = TermsVersionStatus.SCHEDULED;
        this.effectiveFrom = newEffectiveFrom;
        this.enforcementDate = newEnforcementDate;
        // PMD NullAssignment: intentional - a fresh run supersedes the last cancellation.
        this.cancelledAt = null;
        setUpdatedAt(Instant.now());
    }

    /**
     * Gives this draft the code it will go out under, when it is scheduled.
     *
     * @param code the version code, `vX.Y.Z`
     * @throws IllegalStateException if this version is not a DRAFT
     */
    public void assignVersionCode(String code) {
        requireStatus(TermsVersionStatus.DRAFT);
        this.versionCode = Objects.requireNonNull(code, "versionCode is required");
        setUpdatedAt(Instant.now());
    }

    /**
     * Records that the draft's content was edited, so it can be told apart from its siblings.
     *
     * @param now instant of the edit
     * @throws IllegalStateException if this version is not a DRAFT
     */
    public void markEdited(Instant now) {
        requireStatus(TermsVersionStatus.DRAFT);
        setUpdatedAt(Objects.requireNonNull(now, NOW_REQUIRED));
    }

    /**
     * SCHEDULED -> DRAFT, clearing the dates and the version code it was scheduled
     * with, and recording when, so a dangling pre-acceptance or notice can explain
     * itself later (DEC-T24). The code goes back to the pool: a draft only holds one
     * from the moment it is scheduled.
     *
     * @param now instant of the cancellation
     * @throws IllegalStateException if this version is not SCHEDULED
     */
    @SuppressWarnings("PMD.NullAssignment")
    public void cancelSchedule(Instant now) {
        requireStatus(TermsVersionStatus.SCHEDULED);
        this.status = TermsVersionStatus.DRAFT;
        // PMD NullAssignment: intentional - back to DRAFT means no schedule dates.
        this.effectiveFrom = null;
        this.enforcementDate = null;
        this.versionCode = null;
        this.cancelledAt = Objects.requireNonNull(now, NOW_REQUIRED);
        setUpdatedAt(now);
    }

    /**
     * SCHEDULED -> ACTIVE, run by the activation job once {@code effectiveFrom} is due.
     *
     * @throws IllegalStateException if this version is not SCHEDULED
     */
    public void activate() {
        requireStatus(TermsVersionStatus.SCHEDULED);
        this.status = TermsVersionStatus.ACTIVE;
        setUpdatedAt(Instant.now());
    }

    /**
     * ACTIVE -> RETIRED, run by the activation job when a newer version takes over.
     *
     * @param now instant of the retirement
     * @throws IllegalStateException if this version is not ACTIVE
     */
    public void retire(Instant now) {
        requireStatus(TermsVersionStatus.ACTIVE);
        this.status = TermsVersionStatus.RETIRED;
        this.retiredAt = Objects.requireNonNull(now, NOW_REQUIRED);
        setUpdatedAt(now);
    }

    /**
     * Withdraws a DRAFT that never reached SCHEDULED (administrative hygiene).
     * Logical, never physical (see the class comment): sets {@code deleted_at}
     * so this goes through the audited-update path.
     *
     * @param now instant of the withdrawal
     * @throws IllegalStateException if this version is not a DRAFT
     */
    public void deleteDraft(Instant now) {
        requireStatus(TermsVersionStatus.DRAFT);
        setDeletedAt(Objects.requireNonNull(now, NOW_REQUIRED));
    }

    /**
     * Marks that {@code TermsVersionEnforcementReached} was published for this
     * version's {@code enforcementDate}, so the activation job does not fire it again.
     *
     * @param now instant of the notification
     * @throws IllegalStateException if this version is not ACTIVE, or has no {@code enforcementDate}
     */
    public void markEnforcementNotified(Instant now) {
        requireStatus(TermsVersionStatus.ACTIVE);
        if (this.enforcementDate == null) {
            throw new IllegalStateException("This version has no enforcementDate to notify");
        }
        this.enforcementNotifiedAt = Objects.requireNonNull(now, NOW_REQUIRED);
        setUpdatedAt(now);
    }

    private void requireStatus(TermsVersionStatus required) {
        if (this.status != required) {
            throw new IllegalStateException(
                    "Expected status " + required + " but was " + this.status);
        }
    }

    /** @return the public, admin-chosen version identifier */
    public String getVersionCode() {
        return versionCode;
    }

    /** @return the current lifecycle status */
    public TermsVersionStatus getStatus() {
        return status;
    }

    /** @return when this version became (or will become) ACTIVE, or {@code null} while DRAFT */
    public Instant getEffectiveFrom() {
        return effectiveFrom;
    }

    /** @return from when this version starts blocking non-acceptors, or {@code null} if it never does */
    public Instant getEnforcementDate() {
        return enforcementDate;
    }

    /** @return when this version was retired, or {@code null} if it never was */
    public Instant getRetiredAt() {
        return retiredAt;
    }

    /** @return when a SCHEDULED run of this version was cancelled, or {@code null} if never */
    public Instant getCancelledAt() {
        return cancelledAt;
    }

    /** @return when the enforcement-reached notice was published, or {@code null} if never */
    public Instant getEnforcementNotifiedAt() {
        return enforcementNotifiedAt;
    }
}
