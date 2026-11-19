package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Filters of an audit search. Every field is optional; a {@code null} one does
 * not restrict the result.
 *
 * @param entityTypes only entries of these kinds of entity; {@code null} or empty means all; stored as an
 *                    immutable, de-duplicated copy
 * @param entityId   only entries about this audited row (the affected user, for
 *                   {@link AuditEntityType#USER})
 * @param actor      only entries produced by this user
 * @param from       only entries at or after this instant
 * @param to         only entries before this instant
 */
@SuppressWarnings("PMD.CommentSize")
public record AuditFilter(Set<AuditEntityType> entityTypes, UUID entityId, UUID actor,
                          Instant from, Instant to) {

    /** Normalizes the kinds to an immutable set; absent means every kind. */
    @SuppressWarnings("PMD.UnusedAssignment") // compact-constructor reassignment is the record idiom
    public AuditFilter {
        entityTypes = entityTypes == null ? Set.of() : Set.copyOf(entityTypes);
    }

    /**
     * Backward-compatible single-kind constructor.
     * @param entityType one kind, or null for every kind
     * @param entityId audited row identifier
     * @param actor actor identifier
     * @param from inclusive lower time bound
     * @param to exclusive upper time bound
     */
    public AuditFilter(AuditEntityType legacyEntityType, UUID legacyEntityId, UUID legacyActor,
                       Instant legacyFrom, Instant legacyTo) {
        this(legacyEntityType == null ? Set.of() : Set.of(legacyEntityType),
                legacyEntityId, legacyActor, legacyFrom, legacyTo);
    }

    /**
     * @param type a kind of audited entity
     * @return whether the search covers that kind
     */
    public boolean includes(AuditEntityType type) {
        return entityTypes.isEmpty() || entityTypes.contains(type);
    }
}
