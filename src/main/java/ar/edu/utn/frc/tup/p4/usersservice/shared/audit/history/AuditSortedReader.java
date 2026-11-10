package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Parameter;
import jakarta.persistence.Query;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Finds which entries make up a page of the audit log in an order other than
 * newest first. The database orders the whole filtered log, every table at
 * once, so one collation decides the order of the names: merging per-table
 * results in memory would compare them with different rules than the database
 * used to cut each table. It returns the identity of the entries only; the
 * rows are read through their {@link AuditSource}.
 */
@Component
@Transactional(readOnly = true)
@SuppressWarnings("PMD.CommentSize")
public class AuditSortedReader {

    /** The names of a person, or null when the account has none. */
    private static final String NAMES_OF = "NULLIF(TRIM(CONCAT_WS(' ', %1$s.first_names, %1$s.last_names)), '')";

    /** Who wrote a state: the names of the person, else the name of the service. */
    private static final String ACTOR = "COALESCE((SELECT " + NAMES_OF.formatted("u")
            + " FROM users u WHERE u.id = t.last_updated_user), t.last_updated_service)";

    /** A value the log is not ordered by: counting, ordering by instant, a subject without a field. */
    private static final String NO_KEY = "NULL";

    /** The version of a current row, which is not in history yet. */
    private static final String NO_VERSION = "CAST(NULL AS SIGNED)";

    /** The version of an archived state. */
    private static final String VERSION = "t.version";

    /** Room for the SQL of one kind, so the builder does not grow while it is written. */
    private static final int SQL_LENGTH = 1024;

    /** Opens a branch of a CASE. */
    private static final String WHEN = " WHEN ";

    /** Gives the value of a branch of a CASE. */
    private static final String THEN = " THEN ";

    /** Columns every audited table and its history table have, which the filters read. */
    private static final List<String> COMMON_COLUMNS = List.of("id", "updated_at", "last_updated_user");

    /** Column that holds the organization of an organization-scoped kind. */
    private static final String ORGANIZATION_COLUMN = "organization_id";

    /** Tables and readable field of every kind of entity. */
    private static final Map<AuditEntityType, Tables> TABLES = new EnumMap<>(AuditEntityType.class);

    static {
        TABLES.put(AuditEntityType.USER, new Tables("users",
                "COALESCE(" + NAMES_OF.formatted("t") + ", t.email)"));
        TABLES.put(AuditEntityType.WHITELIST_ENTRY, new Tables("email_whitelist", "t.email"));
        TABLES.put(AuditEntityType.WHITELIST_REQUEST, new Tables("whitelist_requests", "t.requested_email"));
        TABLES.put(AuditEntityType.SERVICE_CLIENT, new Tables("service_clients", "t.client_id"));
        TABLES.put(AuditEntityType.GIT_PROVIDER_LINK, new Tables("user_git_provider_links", "t.username"));
        TABLES.put(AuditEntityType.PLATFORM_SETTINGS, new Tables("platform_settings", NO_KEY));
        TABLES.put(AuditEntityType.LEGAL_SETTINGS, new Tables("legal_settings", NO_KEY));
        TABLES.put(AuditEntityType.STAFF_INVITATION, new Tables("staff_invitations", "t.email"));
        for (AuditEntityType type : AuditEntityType.values()) {
            if (!TABLES.containsKey(type)) {
                throw new IllegalStateException("No audit tables for " + type);
            }
        }
    }

    /** Persistence context the log is read through. */
    private final EntityManager entityManager;

    /**
     * Creates the reader.
     *
     * @param persistenceContext persistence context to read through
     */
    public AuditSortedReader(EntityManager persistenceContext) {
        this.entityManager = persistenceContext;
    }

    /**
     * The audited table of a kind and the SQL of its readable field. The
     * history table is the audited one with the {@code _audit} suffix.
     *
     * @param current the audited table
     * @param subject SQL of the field the record is known by, over the alias {@code t}
     */
    private record Tables(String current, String subject) {

        String history() {
            return current + "_audit";
        }
    }

    /**
     * Identity of an entry of the log.
     *
     * @param kind     the kind of audited entity
     * @param entityId id of the audited row
     * @param version  history version, null for the current state of the row
     */
    public record Key(AuditEntityType kind, UUID entityId, Long version) { }

    /**
     * A page of the ordered log.
     *
     * @param keys  the entries of the page, in order
     * @param total how many entries match the filters, across every page
     */
    public record Slice(List<Key> keys, long total) { }

    /**
     * Orders the filtered log and cuts a page out of it.
     *
     * @param sources the kinds to read; the caller leaves out the ones it must not see
     * @param filter the search filters; the entity kinds are not looked at
     * @param sort the order
     * @param page zero-based page index
     * @param size page size
     * @param organizationId organization of the caller, or null for the platform's own rows
     * @return the entries of the page and how many match in all
     */
    public Slice read(Collection<AuditSource<?, ?>> sources, AuditFilter filter, AuditSort sort,
                      int page, int size, UUID organizationId) {
        if (sources.isEmpty()) {
            return new Slice(List.of(), 0);
        }
        Query count = entityManager.createNativeQuery(
                "SELECT COUNT(*) FROM (" + union(sources, filter, null, organizationId) + ") merged");
        long total = ((Number) bind(count, filter, organizationId).getSingleResult()).longValue();

        Query rows = entityManager.createNativeQuery(
                "SELECT kind, entity_id, version FROM (" + union(sources, filter, sort.field(), organizationId)
                        + ") merged ORDER BY " + order(sort));
        List<Key> keys = new ArrayList<>();
        for (Object row : bind(rows, filter, organizationId)
                .setFirstResult(page * size).setMaxResults(size).getResultList()) {
            Object[] columns = (Object[]) row;
            keys.add(new Key(AuditEntityType.valueOf((String) columns[0]),
                    UUID.fromString((String) columns[1]),
                    columns[2] == null ? null : ((Number) columns[2]).longValue()));
        }
        return new Slice(keys, total);
    }

    // Entries without a value go last in either direction. Equal values keep the newest
    // first and then the row id, so an entry never changes page between two requests.
    private static String order(AuditSort sort) {
        String direction = sort.ascending() ? "ASC" : "DESC";
        if (sort.field() == AuditSortField.CHANGED_AT) {
            // Oldest first: the archived states of a row come before its current one.
            return "changed_at " + direction + ", entity_id, version IS NULL " + direction
                    + ", version " + direction + ", kind";
        }
        return "sort_key IS NULL, sort_key " + direction
                + ", changed_at DESC, entity_id, version IS NULL DESC, version DESC, kind";
    }

    private static String union(Collection<AuditSource<?, ?>> sources, AuditFilter filter,
                                AuditSortField field, UUID organizationId) {
        List<String> selects = new ArrayList<>();
        for (AuditSource<?, ?> source : sources) {
            Tables tables = TABLES.get(source.type());
            if (field == AuditSortField.ACTION) {
                selects.add(select(source, new String[] {VERSION, actionOf(source), "(" + states(source) + ")"},
                        filter, organizationId));
            } else {
                String key = sortKey(source.type(), field);
                selects.add(select(source, new String[] {VERSION, key, tables.history()}, filter, organizationId));
                selects.add(select(source, new String[] {NO_VERSION, key, tables.current()}, filter,
                        organizationId));
            }
        }
        return String.join(" UNION ALL ", selects);
    }

    // One SELECT of entries. `parts` is the SQL of the version, of the sort key and of where the
    // entries come from: a table, or a subquery with the columns the filters read.
    private static String select(AuditSource<?, ?> source, String[] parts, AuditFilter filter,
                                 UUID organizationId) {
        StringBuilder sql = new StringBuilder(SQL_LENGTH).append("SELECT '").append(source.type().name())
                .append("' AS kind, t.id AS entity_id, ").append(parts[0])
                .append(" AS version, t.updated_at AS changed_at, ").append(parts[1])
                .append(" AS sort_key FROM ").append(parts[2]).append(" t WHERE 1 = 1");
        if (source.isOrganizationScoped()) {
            sql.append(organizationId == null
                    ? " AND t.organization_id IS NULL" : " AND t.organization_id = :organization");
        }
        if (filter.entityId() != null) {
            sql.append(" AND t.id = :entityId");
        }
        if (filter.actor() != null) {
            sql.append(" AND t.last_updated_user = :actor");
        }
        if (filter.from() != null) {
            sql.append(" AND t.updated_at >= :from");
        }
        if (filter.to() != null) {
            sql.append(" AND t.updated_at < :to");
        }
        return sql.toString();
    }

    // SQL of the value a kind is ordered by, over a table of the kind.
    private static String sortKey(AuditEntityType type, AuditSortField field) {
        if (field == AuditSortField.ACTOR) {
            return ACTOR;
        }
        if (field == AuditSortField.ENTITY) {
            return "'" + type.name() + "'";
        }
        if (field == AuditSortField.SUBJECT) {
            return TABLES.get(type).subject();
        }
        return NO_KEY;
    }

    // Every state of every row of a kind, archived and current, each next to the state the same
    // row had just before (`prev_` columns) and its position in the life of the row. Built over
    // the whole tables on purpose: the filters apply to an entry, never to what it is compared with.
    private static String states(AuditSource<?, ?> source) {
        Tables tables = TABLES.get(source.type());
        Set<String> columns = new LinkedHashSet<>(COMMON_COLUMNS);
        columns.addAll(source.snapshotColumns());
        if (source.isOrganizationScoped()) {
            columns.add(ORGANIZATION_COLUMN);
        }
        String list = columns.stream().map(AuditSortedReader::quoted).collect(Collectors.joining(", "));
        String previous = source.snapshotColumns().stream()
                .map(column -> "LAG(a." + quoted(column) + ") OVER life AS " + quoted("prev_" + column))
                .collect(Collectors.joining(", "));
        return "SELECT a.*, ROW_NUMBER() OVER life AS state_number, " + previous
                + " FROM (SELECT version, " + list + " FROM " + tables.history()
                + " UNION ALL SELECT " + NO_VERSION + ", " + list + " FROM " + tables.current() + ") a"
                + " WINDOW life AS (PARTITION BY a.id ORDER BY a.version IS NULL, a.version)";
    }

    // The rules of AuditAction#of in SQL, in the same order, over the states of a kind.
    private static String actionOf(AuditSource<?, ?> source) {
        List<String> columns = source.snapshotColumns();
        StringBuilder sql = new StringBuilder(SQL_LENGTH).append("CASE WHEN t.state_number = 1").append(THEN)
                .append(literal(AuditAction.CREATED));
        if (columns.contains(AuditAction.DELETED_AT)) {
            sql.append(WHEN).append(changed(AuditAction.DELETED_AT)).append(THEN).append("IF(t.")
                    .append(quoted(AuditAction.DELETED_AT)).append(" IS NULL, ")
                    .append(literal(AuditAction.RESTORED)).append(", ").append(literal(AuditAction.REMOVED))
                    .append(')');
        }
        if (AuditAction.hasRole(source.type())) {
            sql.append(WHEN).append(changed(AuditAction.ROLE)).append(THEN)
                    .append(literal(AuditAction.ROLE_CHANGED));
        }
        AuditAction.statusColumn(source.type()).ifPresent(status -> sql.append(WHEN).append(changed(status))
                .append(THEN).append(literal(AuditAction.STATUS_CHANGED)));
        String anyChanged = columns.stream().map(AuditSortedReader::changed).collect(Collectors.joining(" OR "));
        return sql.append(WHEN).append(anyChanged).append(THEN).append(literal(AuditAction.UPDATED))
                .append(" ELSE ").append(literal(AuditAction.UNCHANGED)).append(" END").toString();
    }

    // Whether a column differs from the previous state. Compared as bytes, like the service
    // compares the values: the collation would call a change of case or of accent no change.
    private static String changed(String column) {
        return "NOT (CAST(t." + quoted(column) + " AS BINARY) <=> CAST(t." + quoted("prev_" + column)
                + " AS BINARY))";
    }

    private static String quoted(String column) {
        return "`" + column + "`";
    }

    private static String literal(AuditAction action) {
        return "'" + action.name() + "'";
    }

    private static Query bind(Query query, AuditFilter filter, UUID organizationId) {
        // A parameter is bound only when the SQL names it: a platform-only kind names no organization.
        for (Parameter<?> parameter : query.getParameters()) {
            switch (parameter.getName()) {
                case "organization" -> query.setParameter("organization", organizationId.toString());
                case "entityId" -> query.setParameter("entityId", filter.entityId().toString());
                case "actor" -> query.setParameter("actor", filter.actor().toString());
                case "from" -> query.setParameter("from", filter.from());
                case "to" -> query.setParameter("to", filter.to());
                default -> throw new IllegalStateException("Unbound parameter " + parameter.getName());
            }
        }
        return query;
    }
}
