package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Parameter;
import jakarta.persistence.Query;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * What the audit log asks the database over every audited table at once.
 *
 * <p>It finds which entries make up a page in an order other than newest
 * first. The database orders the whole filtered log, so one collation decides
 * the order of the names: merging per-table results in memory would compare
 * them with different rules than the database used to cut each table.
 *
 * <p>It also names the action of an entry. That rule lives here and nowhere
 * else, so the name an entry shows is the one the log is ordered by.
 */
@Component
@Transactional(readOnly = true)
@SuppressWarnings("PMD.CommentSize")
public class AuditLogSql {

    /** The names of a person, or null when the account has none. */
    private static final String NAMES_OF = "NULLIF(TRIM(CONCAT_WS(' ', %1$s.first_names, %1$s.last_names)), '')";

    /** Who wrote a state: the names of the person, else the name of the service. */
    private static final String ACTOR = "COALESCE((SELECT " + NAMES_OF.formatted("u")
            + " FROM users u WHERE u.id = t.last_updated_user), t.last_updated_service)";

    /** A value the log is not ordered by: counting, ordering by instant, a subject without a field. */
    private static final String NO_KEY = "NULL";

    /** The version of a current row, which is not in history yet. */
    private static final String CURRENT_VERSION = "CAST(NULL AS SIGNED)";

    /** The version of an archived state. */
    private static final String ARCHIVED_VERSION = "t.version";

    /** Room for the SQL of one kind, so the builder does not grow while it is written. */
    private static final int SQL_LENGTH = 1024;

    /** Opens a branch of a CASE. */
    private static final String WHEN = " WHEN ";

    /** Gives the value of a branch of a CASE. */
    private static final String THEN = " THEN ";

    /** Adds a condition to a SELECT. */
    private static final String AND = " AND ";

    /** Opens the conditions of a SELECT; every condition is then added with AND. */
    private static final String WHERE = " WHERE 1 = 1";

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
    public AuditLogSql(EntityManager persistenceContext) {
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
     * The SQL of the entries one SELECT reads.
     *
     * @param version SQL of the history version of an entry
     * @param sortKey SQL of the value the entries are ordered by
     * @param from    where they come from: a table, or a subquery with the columns the filters read
     */
    private record Entries(String version, String sortKey, String from) { }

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
                    UUID.fromString((String) columns[1]), version(columns[2])));
        }
        return new Slice(keys, total);
    }

    /**
     * Names what every state of some rows did.
     *
     * @param source the kind of the rows
     * @param entityIds ids of the audited rows
     * @return the action of each of their states, archived and current
     */
    public Map<Key, AuditAction> actions(AuditSource<?, ?> source, Collection<UUID> entityIds) {
        Map<Key, AuditAction> actions = new HashMap<>();
        if (entityIds.isEmpty()) {
            return actions;
        }
        Query query = entityManager.createNativeQuery("SELECT t.id, t.version, " + actionOf(source)
                + " FROM (" + states(source, " WHERE id IN (:ids)") + ") t");
        query.setParameter("ids", entityIds.stream().map(UUID::toString).toList());
        List<?> rows = query.getResultList();
        rows.forEach(row -> {
            Object[] columns = (Object[]) row;
            actions.put(new Key(source.type(), UUID.fromString((String) columns[0]), version(columns[1])),
                    AuditAction.valueOf((String) columns[2]));
        });
        return actions;
    }

    private static Long version(Object column) {
        return column == null ? null : ((Number) column).longValue();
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
                String states = states(source, matchingRows(source, filter, organizationId));
                selects.add(select(source, new Entries(ARCHIVED_VERSION, actionOf(source), "(" + states + ")"),
                        filter, organizationId));
            } else {
                String key = sortKey(source.type(), field);
                selects.add(select(source, new Entries(ARCHIVED_VERSION, key, tables.history()), filter, organizationId));
                selects.add(select(source, new Entries(CURRENT_VERSION, key, tables.current()), filter,
                        organizationId));
            }
        }
        return String.join(" UNION ALL ", selects);
    }

    private static String select(AuditSource<?, ?> source, Entries entries, AuditFilter filter,
                                 UUID organizationId) {
        return new StringBuilder(SQL_LENGTH).append("SELECT '").append(source.type().name())
                .append("' AS kind, t.id AS entity_id, ").append(entries.version())
                .append(" AS version, t.updated_at AS changed_at, ").append(entries.sortKey())
                .append(" AS sort_key FROM ").append(entries.from()).append(" t").append(WHERE)
                .append(conditions(source, filter, organizationId, "t")).toString();
    }

    // The filters and the organization scope as conditions over an alias, each led by AND.
    private static String conditions(AuditSource<?, ?> source, AuditFilter filter, UUID organizationId,
                                     String alias) {
        StringBuilder sql = new StringBuilder(SQL_LENGTH);
        if (source.isOrganizationScoped()) {
            sql.append(AND).append(alias).append(organizationId == null
                    ? ".organization_id IS NULL" : ".organization_id = :organization");
        }
        if (filter.entityId() != null) {
            sql.append(AND).append(alias).append(".id = :entityId");
        }
        if (filter.actor() != null) {
            sql.append(AND).append(alias).append(".last_updated_user = :actor");
        }
        if (filter.from() != null) {
            sql.append(AND).append(alias).append(".updated_at >= :from");
        }
        if (filter.to() != null) {
            sql.append(AND).append(alias).append(".updated_at < :to");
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

    // Restricts the states to the rows that have an entry the search matches, so the comparison
    // does not walk the history of rows the page cannot show. A row comes whole or not at all:
    // the filters pick rows here and entries outside, never the state an entry is compared with.
    private static String matchingRows(AuditSource<?, ?> source, AuditFilter filter, UUID organizationId) {
        String conditions = conditions(source, filter, organizationId, "m");
        if (conditions.isEmpty()) {
            return "";
        }
        Tables tables = TABLES.get(source.type());
        return " WHERE id IN (SELECT m.id FROM " + tables.history() + " m" + WHERE + conditions
                + " UNION SELECT m.id FROM " + tables.current() + " m" + WHERE + conditions + ")";
    }

    // Every state of the rows of a kind, archived and current, each next to the state the same
    // row had just before (`prev_` columns) and its position in the life of the row.
    private static String states(AuditSource<?, ?> source, String rows) {
        Tables tables = TABLES.get(source.type());
        Set<String> columns = new LinkedHashSet<>(COMMON_COLUMNS);
        columns.addAll(source.snapshotColumns());
        if (source.isOrganizationScoped()) {
            columns.add(ORGANIZATION_COLUMN);
        }
        String list = columns.stream().map(AuditLogSql::quoted).collect(Collectors.joining(", "));
        String previous = source.snapshotColumns().stream()
                .map(column -> "LAG(a." + quoted(column) + ") OVER life AS " + quoted("prev_" + column))
                .collect(Collectors.joining(", "));
        return "SELECT a.*, ROW_NUMBER() OVER life AS state_number, " + previous
                + " FROM (SELECT version, " + list + " FROM " + tables.history() + rows
                + " UNION ALL SELECT " + CURRENT_VERSION + ", " + list + " FROM " + tables.current() + rows + ") a"
                + " WINDOW life AS (PARTITION BY a.id ORDER BY a.version IS NULL, a.version)";
    }

    // What a state did, over the states of a kind; the first rule that matches wins.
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
        String anyChanged = columns.stream().map(AuditLogSql::changed).collect(Collectors.joining(" OR "));
        return sql.append(WHEN).append(anyChanged).append(THEN).append(literal(AuditAction.UPDATED))
                .append(" ELSE ").append(literal(AuditAction.UNCHANGED)).append(" END").toString();
    }

    // Whether a column differs from the previous state. Compared as bytes: the collation
    // would call a change of case or of accent no change.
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
