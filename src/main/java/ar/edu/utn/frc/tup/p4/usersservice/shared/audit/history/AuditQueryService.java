package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Read-only search over the audited tables and their history tables, merged
 * into one log, newest first unless the search asks for another order. Each
 * audited row contributes the states it had before its updates and, as its
 * newest entry, the state it has now.
 */
@Service
@Transactional(readOnly = true)
@SuppressWarnings("PMD.CommentSize")
public class AuditQueryService {

    /** Largest page the log can return. */
    public static final int MAX_PAGE_SIZE = 100;

    /** Most entries per table one request may read, i.e. {@code (page + 1) * size}. */
    public static final int MAX_WINDOW = 10_000;

    /** Wire name of the page index in an error item. */
    private static final String FIELD_PAGE = "page";

    /**
     * Order of the log: newest first. When two entries share an instant the
     * history version breaks the tie, and a current state, which has none,
     * comes before the history of the same row.
     */
    private static final Comparator<AuditEntryResponse> NEWEST_FIRST =
            Comparator.comparing(AuditEntryResponse::changedAt).reversed()
                    .thenComparing(Comparator.comparing(AuditEntryResponse::version,
                            Comparator.nullsLast(Comparator.<Long>naturalOrder())).reversed())
                    .thenComparing(AuditEntryResponse::entityType);

    /** The kinds of entity the log covers, in the order of {@link AuditEntityType}. */
    private final Map<AuditEntityType, AuditSource<?, ?>> sources = new EnumMap<>(AuditEntityType.class);

    /** Orders the log in the database when the order is not newest first, and names the actions. */
    private final AuditLogSql logSql;

    /**
     * Creates the service with the kinds of entity it covers.
     *
     * @param auditSources one source per kind of audited entity
     * @param auditLogSql orders the log in the database and names the actions
     * @throws IllegalStateException when a kind has two sources or none: a kind without a
     *         source would silently return nothing, and a second one would replace the first
     */
    AuditQueryService(List<AuditSource<?, ?>> auditSources, AuditLogSql auditLogSql) {
        this.logSql = auditLogSql;
        for (AuditSource<?, ?> source : auditSources) {
            if (sources.put(source.type(), source) != null) {
                throw new IllegalStateException("More than one audit source for " + source.type());
            }
        }
        for (AuditEntityType type : AuditEntityType.values()) {
            if (!sources.containsKey(type)) {
                throw new IllegalStateException("No audit source for " + type);
            }
        }
    }

    /**
     * Searches the platform-level audit log: organization-scoped rows are
     * those of the platform itself, and the platform-only kinds are included.
     *
     * @param filter the search filters
     * @param page zero-based page index
     * @param size page size, between 1 and {@link #MAX_PAGE_SIZE}
     * @return the requested page and the total number of matching entries
     */
    public AuditPageResponse search(AuditFilter filter, int page, int size) {
        return search(filter, page, size, null);
    }

    /**
     * Searches the audit log inside the caller's organization scope.
     *
     * <p>Every table is read up to the end of the requested page, the results
     * are merged and the page is cut out of the merge: the tables cannot be
     * paged independently without breaking the global order.
     *
     * <p>Kinds that belong to an organization show only rows whose persisted
     * organization matches {@code organizationId} (platform rows when it is
     * null); platform-only kinds show nothing to an organization caller.
     *
     * @param filter the search filters
     * @param page zero-based page index
     * @param size page size, between 1 and {@link #MAX_PAGE_SIZE}
     * @param organizationId trusted organization of the caller, or null for the platform
     * @return the requested page and the total number of matching entries
     */
    public AuditPageResponse search(AuditFilter filter, int page, int size, UUID organizationId) {
        validate(filter, page, size);
        PageRequest window = PageRequest.of(0, (int) ((page + 1L) * size),
                Sort.by(Sort.Direction.DESC, "updatedAt").and(Sort.by(Sort.Direction.DESC, "version")));

        List<AuditEntryResponse> merged = new ArrayList<>();
        long total = 0;
        for (AuditSource<?, ?> source : sources.values()) {
            if (filter.includes(source.type())) {
                total += source.collect(filter, window, merged, organizationId);
            }
        }

        List<AuditEntryResponse> items = merged.stream()
                .sorted(NEWEST_FIRST)
                .skip((long) page * size)
                .limit(size)
                .map(entry -> sources.get(entry.entityType()).withChangedFields(entry))
                .toList();
        return new AuditPageResponse(named(items), page, size, total);
    }

    /**
     * Searches the audit log inside the caller's organization scope, in the
     * order asked for. The order applies to every matching entry before the
     * page is cut, and the page limits are those of the newest-first search.
     *
     * @param filter the search filters
     * @param sort the order of the log
     * @param page zero-based page index
     * @param size page size, between 1 and {@link #MAX_PAGE_SIZE}
     * @param organizationId trusted organization of the caller, or null for the platform
     * @return the requested page and the total number of matching entries
     */
    public AuditPageResponse search(AuditFilter filter, AuditSort sort, int page, int size,
                                    UUID organizationId) {
        if (sort.isNewestFirst()) {
            return search(filter, page, size, organizationId);
        }
        validate(filter, page, size);
        List<AuditSource<?, ?>> visible = sources.values().stream()
                .filter(source -> filter.includes(source.type())
                        && !OrganizationScope.hidden(source.isOrganizationScoped(), organizationId))
                .toList();
        AuditLogSql.Slice slice = logSql.read(visible, filter, sort, page, size, organizationId);
        // One read per kind and table, not one per entry.
        Map<AuditLogSql.Key, AuditEntryResponse> found = new HashMap<>();
        slice.keys().stream().collect(Collectors.groupingBy(AuditLogSql.Key::kind))
                .forEach((kind, keys) -> found.putAll(sources.get(kind).entries(keys)));
        List<AuditEntryResponse> items = slice.keys().stream()
                .map(key -> sources.get(key.kind()).withChangedFields(present(found.get(key), key)))
                .toList();
        return new AuditPageResponse(named(items), page, size, slice.total());
    }

    // Names what each entry of a page did, with one query per kind of entity in the page.
    private List<AuditEntryResponse> named(List<AuditEntryResponse> entries) {
        Map<AuditEntityType, Set<UUID>> rows = new EnumMap<>(AuditEntityType.class);
        entries.forEach(entry -> rows.computeIfAbsent(entry.entityType(), kind -> new HashSet<>())
                .add(entry.entityId()));
        Map<AuditLogSql.Key, AuditAction> actions = new HashMap<>();
        rows.forEach((kind, ids) -> actions.putAll(logSql.actions(sources.get(kind), ids)));
        return entries.stream().map(entry -> {
            AuditLogSql.Key key = new AuditLogSql.Key(entry.entityType(), entry.entityId(), entry.version());
            return entry.withAction(present(actions.get(key), key));
        }).toList();
    }

    // Rows are never deleted and a search reads inside one transaction, so an entry the search
    // found is there to be read. A page that silently came short would hide the entry: fail.
    private static <T> T present(T value, AuditLogSql.Key key) {
        if (value == null) {
            throw new IllegalStateException("Audit entry " + key + " was found by the search and cannot be read");
        }
        return value;
    }

    private void validate(AuditFilter filter, int page, int size) {
        if (page < 0) {
            throw ApiException.belowMinimum("page must not be negative", FIELD_PAGE, 0);
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw ApiException.outOfRange("size must be between 1 and " + MAX_PAGE_SIZE, "size", 1, MAX_PAGE_SIZE);
        }
        if ((page + 1L) * size > MAX_WINDOW) {
            throw ApiException.outOfRange("(page + 1) * size must not exceed " + MAX_WINDOW, FIELD_PAGE, 0,
                    MAX_WINDOW / size - 1);
        }
        if (filter.from() != null && filter.to() != null && !filter.from().isBefore(filter.to())) {
            throw ApiException.invalidValue("from must be before to", "from");
        }
    }
}
