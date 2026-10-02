package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import java.time.Instant;
import java.util.UUID;

/**
 * Filters of an audit search. Every field is optional; a {@code null} one does
 * not restrict the result.
 *
 * @param entityType only entries of this kind of entity
 * @param entityId   only entries about this audited row (the affected user, for
 *                   {@link AuditEntityType#USER})
 * @param actor      only entries produced by this user
 * @param from       only entries at or after this instant
 * @param to         only entries before this instant
 */
@SuppressWarnings("PMD.CommentSize")
public record AuditFilter(AuditEntityType entityType, UUID entityId, UUID actor,
                          Instant from, Instant to) { }
