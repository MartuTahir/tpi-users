package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.BaseAuditableEntity;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * One kind of audited entity as the log sees it: the history table with the
 * states the rows had, and the table itself with the state they have now.
 *
 * @param <H> the history row type
 * @param <E> the audited entity type
 */
@SuppressWarnings("PMD.CommentSize")
final class AuditSource<H extends AuditRecord, E extends BaseAuditableEntity> {

    /** The kind of entity. */
    private final AuditEntityType kind;

    /** The history table. */
    private final AuditRecordRepository<H> history;

    /** The audited entity, for its current rows. */
    private final Class<E> currentType;

    /** Reader of the current rows. */
    private final CurrentStateReader currentState;

    /** Columns a history row shows. */
    private final AuditSnapshots.Columns<H> historyColumns;

    /** Columns a current row shows. */
    private final AuditSnapshots.Columns<E> currentColumns;

    /** Whether the rows belong to an organization; false for platform-only kinds. */
    private final boolean scoped;

    // One @param per collaborator exceeds PMD's 6-line CommentSize cap.
    AuditSource(AuditEntityType entityType, AuditRecordRepository<H> historyRepository,
                Class<E> entityClass, CurrentStateReader reader,
                AuditSnapshots.Columns<H> historyShown, AuditSnapshots.Columns<E> currentShown,
                boolean organizationScoped) {
        this.kind = entityType;
        this.history = historyRepository;
        this.currentType = entityClass;
        this.currentState = reader;
        this.historyColumns = historyShown;
        this.currentColumns = currentShown;
        this.scoped = organizationScoped;
    }

    AuditEntityType type() {
        return kind;
    }

    boolean isOrganizationScoped() {
        return scoped;
    }

    /**
     * @return the snapshot keys of the kind, which are the names of its columns in both tables
     */
    List<String> snapshotColumns() {
        return historyColumns.names();
    }

    /**
     * Adds to {@code into} the newest entries that match, history and current
     * rows alike, up to the window.
     *
     * @param filter the search filters
     * @param window how many of the newest entries of each table to read
     * @param into where the entries go
     * @param organizationId organization of the caller, or null for the platform
     * @return how many entries match in all; zero for a platform-only kind asked by an organization
     */
    long collect(AuditFilter filter, PageRequest window, List<AuditEntryResponse> into, UUID organizationId) {
        if (OrganizationScope.hidden(scoped, organizationId)) {
            return 0;
        }
        Page<H> past = history.findAll(matching(filter, scoped, organizationId), window);
        past.forEach(row -> into.add(archived(row)));

        CurrentStateReader.Found<E> now = currentState.read(currentType, filter, window.getPageSize(), scoped, organizationId);
        now.rows().forEach(row -> into.add(current(row)));

        return past.getTotalElements() + now.total();
    }

    /**
     * Reads one entry by its identity, as a search ordered by the database finds it.
     *
     * @param entityId id of the audited row
     * @param version history version, or null for the current state of the row
     * @return the entry, empty when the row is not there
     */
    Optional<AuditEntryResponse> entry(UUID entityId, Long version) {
        return version == null
                ? currentState.find(currentType, entityId).map(this::current)
                : history.findById(version).map(this::archived);
    }

    private AuditEntryResponse archived(H row) {
        return new AuditEntryResponse(
                kind, row.getEntityId(), row.getVersion(), row.getUpdatedAt(),
                row.getLastUpdatedUser(), row.getLastUpdatedService(), row.getLastUpdatedTraceId(),
                historyColumns.of(row), false, null, null);
    }

    private AuditEntryResponse current(E row) {
        return new AuditEntryResponse(
                kind, row.getId(), null, row.getUpdatedAt(),
                row.getLastUpdatedUser(), row.getLastUpdatedService(), row.getLastUpdatedTraceId(),
                currentColumns.of(row), true, null, null);
    }

    /**
     * Tells what an entry changed: the columns whose value differs from the
     * state the same row had just before.
     *
     * @param entry an entry of this kind
     * @return the entry with its changed columns, null when the row has no
     *         earlier state, and the action those columns read as
     */
    AuditEntryResponse withChangedFields(AuditEntryResponse entry) {
        Optional<H> before = entry.current()
                ? history.findFirstByEntityIdOrderByVersionDesc(entry.entityId())
                : history.findFirstByEntityIdAndVersionLessThanOrderByVersionDesc(
                        entry.entityId(), entry.version());
        List<String> changedFields = before
                .map(row -> changed(historyColumns.of(row), entry.snapshot()))
                .orElse(null);
        return new AuditEntryResponse(entry.entityType(), entry.entityId(), entry.version(),
                entry.changedAt(), entry.actorUser(), entry.actorService(), entry.traceId(),
                entry.snapshot(), entry.current(), changedFields,
                AuditAction.of(kind, entry.snapshot(), changedFields));
    }

    private static List<String> changed(Map<String, Object> before, Map<String, Object> after) {
        return after.keySet().stream()
                .filter(column -> !Objects.equals(before.get(column), after.get(column)))
                .toList();
    }

    private static <T extends AuditRecord> Specification<T> matching(AuditFilter filter, boolean scoped,
                                                                     UUID organizationId) {
        return (root, query, builder) -> {
            List<Predicate> predicates = new ArrayList<>();
            OrganizationScope.restrict(predicates, builder, root, scoped, organizationId);
            if (filter.entityId() != null) {
                predicates.add(builder.equal(root.get("entityId"), filter.entityId()));
            }
            if (filter.actor() != null) {
                predicates.add(builder.equal(root.get("lastUpdatedUser"), filter.actor()));
            }
            if (filter.from() != null) {
                predicates.add(builder.greaterThanOrEqualTo(root.get("updatedAt"), filter.from()));
            }
            if (filter.to() != null) {
                predicates.add(builder.lessThan(root.get("updatedAt"), filter.to()));
            }
            return builder.and(predicates.toArray(new Predicate[0]));
        };
    }
}
