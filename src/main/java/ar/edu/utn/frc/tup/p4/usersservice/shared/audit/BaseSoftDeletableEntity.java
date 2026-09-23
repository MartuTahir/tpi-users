package ar.edu.utn.frc.tup.p4.usersservice.shared.audit;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;

import java.time.Instant;

/**
 * Soft deletion for audited entities: rows are never physically deleted, the
 * timestamp is what takes them out of the active set.
 */
@MappedSuperclass
// A mapped superclass has nothing to initialise, so PMD asking for an explicit
// constructor cannot be satisfied: an empty one trips UnnecessaryConstructor.
@SuppressWarnings("PMD.AtLeastOneConstructor")
public abstract class BaseSoftDeletableEntity extends BaseAuditableEntity {

    /** Instant the row was logically deleted, or {@code null} when active. */
    @Column(name = "deleted_at")
    private Instant deletedAt;

    /**
     * Returns when the row was logically deleted.
     *
     * @return the deletion instant, or {@code null} when the row is active
     */
    public Instant getDeletedAt() {
        return deletedAt;
    }

    /**
     * Marks the row as deleted without removing it.
     *
     * @param deletionInstant the instant of the logical deletion
     */
    protected void setDeletedAt(Instant deletionInstant) {
        this.deletedAt = deletionInstant;
    }
}
