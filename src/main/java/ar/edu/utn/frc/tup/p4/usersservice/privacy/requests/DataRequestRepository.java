package ar.edu.utn.frc.tup.p4.usersservice.privacy.requests;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** JDBC access to data_requests. All instants are UTC. */
@SuppressWarnings({"PMD.CommentSize", "PMD.FieldDeclarationsShouldBeAtStartOfClass",
        "PMD.AvoidDuplicateLiterals", "PMD.UnusedFormalParameter", "PMD.InsufficientStringBufferDeclaration"})
@Repository
public class DataRequestRepository {

    /** Column list shared by every select. */
    private static final String COLUMNS = "id, number, scope_key, user_id, type, status, "
            + "locale, requester_type, channel, intake_by, declared_received_at, "
            + "response_channel, resolution_tier, tier_reason, due_at, warning_at, overdue, "
            + "identity_method, decision, decision_norm, scope_data_keys, created_at";

    /** Maps a row. */
    private static final RowMapper<DataRequest> MAPPER = DataRequestRepository::map;

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** @param jdbcTemplate JDBC access */
    public DataRequestRepository(JdbcTemplate jdbcTemplate) {
        this.jdbc = jdbcTemplate;
    }

    /**
     * Filters of a listing.
     *
     * @param scopeKey organization id or PLATFORM
     * @param tiers    tiers to include
     * @param status   one status, or null for all
     * @param userId   one person, or null for everybody
     * @param excludeUserId a person whose requests are hidden (the caller's own), or null
     */
    public record Filter(String scopeKey, List<ResolutionTier> tiers, DataRequestStatus status,
                         UUID userId, UUID excludeUserId) { }

    /**
     * Inserts a request.
     *
     * @param r        the request
     * @param loadedAt when it was loaded into the system
     */
    public void insert(DataRequest r, Instant loadedAt) {
        jdbc.update("INSERT INTO data_requests (id, number, scope_key, organization_id, user_id, "
                + "type, status, locale, requester_type, channel, intake_by, declared_received_at, "
                + "loaded_at, response_channel, resolution_tier, tier_reason, due_at, warning_at, "
                + "overdue, identity_method, scope_data_keys, created_at, updated_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                r.id().toString(), r.number(), r.scopeKey(),
                r.organizationId() == null ? null : r.organizationId().toString(),
                r.userId().toString(), r.type().name(), r.status().name(), r.locale(),
                r.requesterType().name(), r.channel(),
                r.intakeBy() == null ? null : r.intakeBy().toString(),
                utc(r.declaredReceivedAt()), utc(loadedAt), r.responseChannel(),
                r.tier().name(), r.tierReason(), utc(r.dueAt()), utc(r.warningAt()),
                r.overdue(), r.identityMethod(), r.scopeDataKeys(), utc(r.createdAt()),
                utc(r.createdAt()));
    }

    /**
     * @param id request id
     * @return the request, if any
     */
    public Optional<DataRequest> find(UUID id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM data_requests WHERE id = ?", MAPPER,
                id.toString()).stream().findFirst();
    }

    /**
     * Moves the request to a new status, only if it still has the expected one.
     *
     * @param id       request id
     * @param expected status the caller read
     * @param next     new status
     * @param now      update instant
     * @return whether the row changed (false: someone else moved it first)
     */
    public boolean transition(UUID id, DataRequestStatus expected, DataRequestStatus next,
                              Instant now) {
        return jdbc.update("UPDATE data_requests SET status = ?, version = version + 1, "
                + "updated_at = ?, closed_at = IF(? IN ('INFORMED', 'REJECTED', 'FAILED', "
                + "'CANCELLED'), ?, closed_at) WHERE id = ? AND status = ?",
                next.name(), utc(now), next.name(), utc(now), id.toString(),
                expected.name()) == 1;
    }

    /**
     * Records that the identity was verified.
     *
     * @param id       request id
     * @param method   REAUTH or ADMIN_VERIFIED
     * @param verifier who verified, or null for REAUTH
     * @param now      verification instant
     */
    public void markIdentityVerified(UUID id, String method, UUID verifier, Instant now) {
        jdbc.update("UPDATE data_requests SET identity_method = ?, identity_verified_by = ?, "
                + "identity_verified_at = ? WHERE id = ?", method,
                verifier == null ? null : verifier.toString(), utc(now), id.toString());
    }

    /**
     * Stores the resolver decision.
     *
     * @param id            request id
     * @param decision      the decision
     * @param norm          legal basis, for rejections and partial decisions
     * @param justification encrypted justification id, or null
     * @param scopeKeys     data keys kept in a partial approval, or null
     * @param decidedBy     the resolver
     * @param now           decision instant
     */
    public void storeDecision(UUID id, DataRequestDecision decision, String norm,
                              String justification, String scopeKeys, UUID decidedBy,
                              Instant now) {
        jdbc.update("UPDATE data_requests SET decision = ?, decision_norm = ?, "
                + "decision_justification_id = ?, scope_data_keys = COALESCE(?, scope_data_keys), "
                + "decided_by = ?, decided_at = ? WHERE id = ?", decision.name(), norm,
                justification, scopeKeys, decidedBy.toString(), utc(now), id.toString());
    }

    /**
     * @param year the year of the number
     * @return the next sequence value of that year
     */
    public long nextSequence(int year) {
        jdbc.update("INSERT INTO data_request_sequences (year, last_number) VALUES (?, 0) "
                + "ON DUPLICATE KEY UPDATE last_number = last_number", year);
        jdbc.update("UPDATE data_request_sequences SET last_number = LAST_INSERT_ID(last_number + 1) "
                + "WHERE year = ?", year);
        Long value = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        return value == null ? 1 : value;
    }

    /**
     * @param userId the person
     * @param since  start of the window
     * @return how many requests the person filed since then
     */
    public int countFiledSince(UUID userId, Instant since) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM data_requests "
                + "WHERE user_id = ? AND created_at >= ?", Integer.class, userId.toString(),
                utc(since));
        return count == null ? 0 : count;
    }

    /**
     * @param userId the person
     * @param since  start of the window
     * @return when the oldest request of the window was filed
     */
    public Optional<Instant> oldestFiledSince(UUID userId, Instant since) {
        return jdbc.query("SELECT created_at FROM data_requests WHERE user_id = ? "
                + "AND created_at >= ? ORDER BY created_at ASC LIMIT 1",
                (rs, row) -> instant(rs, "created_at"), userId.toString(), utc(since))
                .stream().findFirst();
    }

    /**
     * @param filter the filters
     * @param size   page size
     * @param offset first row
     * @return the matching requests, oldest deadline first
     */
    public List<DataRequest> page(Filter filter, int size, int offset) {
        List<Object> args = new ArrayList<>();
        String where = where(filter, args);
        args.add(size);
        args.add(offset);
        return jdbc.query("SELECT " + COLUMNS + " FROM data_requests " + where
                + " ORDER BY due_at ASC, id ASC LIMIT ? OFFSET ?", MAPPER, args.toArray());
    }

    /**
     * @param filter the filters
     * @return how many requests match
     */
    public long count(Filter filter) {
        List<Object> args = new ArrayList<>();
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM data_requests "
                + where(filter, args), Long.class, args.toArray());
        return total == null ? 0 : total;
    }

    /**
     * @param filter the filters
     * @return request counts by status
     */
    public Map<String, Long> countsByStatus(Filter filter) {
        List<Object> args = new ArrayList<>();
        Map<String, Long> counts = new java.util.TreeMap<>();
        jdbc.query("SELECT status, COUNT(*) FROM data_requests " + where(filter, args)
                + " GROUP BY status", rs -> {
            counts.put(rs.getString(1), rs.getLong(2));
        }, args.toArray());
        return counts;
    }

    /**
     * @param userId the person
     * @return their requests, newest first
     */
    public List<DataRequest> ofUser(UUID userId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM data_requests WHERE user_id = ? "
                + "ORDER BY created_at DESC", MAPPER, userId.toString());
    }

    /**
     * @param now current instant
     * @return open, not yet flagged requests whose deadline passed
     */
    public List<DataRequest> dueForExpiry(Instant now) {
        return jdbc.query("SELECT " + COLUMNS + " FROM data_requests WHERE overdue = FALSE "
                + "AND due_at < ? AND status NOT IN ('INFORMED', 'REJECTED', 'FAILED', 'CANCELLED')",
                MAPPER, utc(now));
    }

    /**
     * @param now current instant
     * @return open requests that reached their warning date and were not warned
     */
    public List<DataRequest> dueForWarning(Instant now) {
        return jdbc.query("SELECT " + COLUMNS + " FROM data_requests WHERE warned_at IS NULL "
                + "AND overdue = FALSE AND warning_at <= ? AND status NOT IN ('INFORMED', "
                + "'REJECTED', 'FAILED', 'CANCELLED')", MAPPER, utc(now));
    }

    /**
     * @param id  request id
     * @param now the instant
     */
    public void markWarned(UUID id, Instant now) {
        jdbc.update("UPDATE data_requests SET warned_at = ? WHERE id = ?", utc(now), id.toString());
    }

    /**
     * @param id  request id
     * @param now the instant
     */
    public void markOverdue(UUID id, Instant now) {
        jdbc.update("UPDATE data_requests SET overdue = TRUE, updated_at = ? WHERE id = ?",
                utc(now), id.toString());
    }

    private static String where(Filter f, List<Object> args) {
        StringBuilder sql = new StringBuilder("WHERE 1 = 1");
        if (f.scopeKey() != null) {
            sql.append(" AND scope_key = ?");
            args.add(f.scopeKey());
        }
        sql.append(" AND resolution_tier IN (");
        for (int i = 0; i < f.tiers().size(); i++) {
            sql.append(i == 0 ? "?" : ", ?");
            args.add(f.tiers().get(i).name());
        }
        sql.append(')');
        if (f.status() != null) {
            sql.append(" AND status = ?");
            args.add(f.status().name());
        }
        if (f.userId() != null) {
            sql.append(" AND user_id = ?");
            args.add(f.userId().toString());
        }
        if (f.excludeUserId() != null) {
            sql.append(" AND user_id <> ?");
            args.add(f.excludeUserId().toString());
        }
        return sql.toString();
    }

    private static LocalDateTime utc(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        LocalDateTime value = rs.getObject(column, LocalDateTime.class);
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    private static UUID uuid(String value) {
        return value == null ? null : UUID.fromString(value);
    }

    private static DataRequest map(ResultSet rs, int row) throws SQLException {
        String decision = rs.getString("decision");
        return new DataRequest(UUID.fromString(rs.getString("id")), rs.getString("number"),
                rs.getString("scope_key"), UUID.fromString(rs.getString("user_id")),
                DataRequestType.valueOf(rs.getString("type")),
                DataRequestStatus.valueOf(rs.getString("status")), rs.getString("locale"),
                RequesterType.valueOf(rs.getString("requester_type")), rs.getString("channel"),
                uuid(rs.getString("intake_by")), instant(rs, "declared_received_at"),
                rs.getString("response_channel"),
                ResolutionTier.valueOf(rs.getString("resolution_tier")),
                rs.getString("tier_reason"), instant(rs, "due_at"), instant(rs, "warning_at"),
                rs.getBoolean("overdue"), rs.getString("identity_method"),
                decision == null ? null : DataRequestDecision.valueOf(decision),
                rs.getString("decision_norm"), rs.getString("scope_data_keys"),
                instant(rs, "created_at"));
    }
}
