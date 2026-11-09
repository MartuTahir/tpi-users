package ar.edu.utn.frc.tup.p4.usersservice.privacy.audit;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.AuditEntryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.VerifyResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CollectionPageResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Reads the audit chains. An organization admin reads all of the
 * organization's chain; platform reads the PLATFORM chain (which also holds the
 * requests of organization admins, so their colleagues never see them). Every
 * read of the audit is itself logged as a sensitive read.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.FieldDeclarationsShouldBeAtStartOfClass"})
@Service
public class PrivacyAuditQueryService {

    /** Largest page. */
    private static final int MAX_PAGE_SIZE = 100;

    /** Initial size of the WHERE clause builder. */
    private static final int WHERE_CAPACITY = 64;

    /** Default page size. */
    private static final int DEFAULT_PAGE_SIZE = 20;

    /** Most entries one CSV export carries. */
    private static final int CSV_LIMIT = 10000;

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Verifies chains. */
    private final PrivacyChainVerifier verifier;

    /** Audit chains. */
    private final PrivacyAuditService audit;

    /**
     * @param jdbcTemplate JDBC access
     * @param chainVerifier verifies chains
     * @param auditService audit chains
     */
    public PrivacyAuditQueryService(JdbcTemplate jdbcTemplate, PrivacyChainVerifier chainVerifier,
                                    PrivacyAuditService auditService) {
        this.jdbc = jdbcTemplate;
        this.verifier = chainVerifier;
        this.audit = auditService;
    }

    /**
     * @param scopeKey organization id or PLATFORM
     * @param table    AUDIT (actions) or ACCESS (sensitive reads)
     * @param actorId  only entries of this actor, or null
     * @param action   only this action, or null
     * @param readerId who reads (logged)
     * @param page     zero-based page
     * @param size     page size, capped at 100
     * @return the page, newest first
     */
    @Transactional
    public CollectionPageResponse<AuditEntryResponse> page(String scopeKey, ChainTable table,
                                                           UUID actorId, String action,
                                                           UUID readerId, int page, int size) {
        audit.access(scopeKey, "AUDIT_READ", readerId, null, table.name());
        int pageSize = size <= 0 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        int pageNumber = Math.max(page, 0);
        List<Object> args = new ArrayList<>();
        args.add(table.chainKey(scopeKey));
        StringBuilder clause = new StringBuilder(WHERE_CAPACITY).append(" WHERE chain_key = ?");
        if (actorId != null) {
            clause.append(" AND actor_id = ?");
            args.add(actorId.toString());
        }
        if (action != null && !action.isBlank()) {
            clause.append(" AND action = ?");
            args.add(action);
        }
        String where = clause.toString();
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM " + table.table() + where, Long.class,
                args.toArray());
        long count = total == null ? 0 : total;
        args.add(pageSize);
        args.add(pageNumber * pageSize);
        List<AuditEntryResponse> content = jdbc.query("SELECT seq, action, actor_id, subject_user_id, "
                + "scope, outcome, created_at FROM " + table.table() + where
                + " ORDER BY seq DESC LIMIT ? OFFSET ?", (rs, row) -> map(rs), args.toArray());
        return new CollectionPageResponse<>(content, pageNumber, pageSize, count,
                (int) Math.ceil(count / (double) pageSize));
    }

    /**
     * "My movements": everything the admin did, in every chain of the scope.
     *
     * @param scopeKey organization id or PLATFORM
     * @param actorId  the admin
     * @return their actions and reads, newest first (capped at 200)
     */
    @Transactional(readOnly = true)
    public List<AuditEntryResponse> mine(String scopeKey, UUID actorId) {
        List<AuditEntryResponse> all = new ArrayList<>();
        for (ChainTable table : List.of(ChainTable.AUDIT, ChainTable.ACCESS)) {
            all.addAll(jdbc.query("SELECT seq, action, actor_id, subject_user_id, scope, outcome, "
                    + "created_at FROM " + table.table() + " WHERE chain_key = ? AND actor_id = ? "
                    + "ORDER BY created_at DESC LIMIT 200", (rs, row) -> map(rs),
                    table.chainKey(scopeKey), actorId.toString()));
        }
        all.sort((a, b) -> b.createdAt().compareTo(a.createdAt()));
        return all;
    }

    /**
     * @param scopeKey organization id or PLATFORM
     * @return the integrity of the three chains of the scope
     */
    @Transactional(readOnly = true)
    public List<VerifyResponse> verify(String scopeKey) {
        return verifyChains(scopeKey);
    }

    /**
     * The entries of a chain as CSV, newest first (capped). The export is itself a sensitive read and is
     * logged. Cells that a spreadsheet could take for a formula are neutralized.
     *
     * @param scopeKey organization id or PLATFORM
     * @param table    AUDIT (actions) or ACCESS (sensitive reads)
     * @param readerId who exports (logged)
     * @return the CSV text
     */
    @Transactional
    public String csv(String scopeKey, ChainTable table, UUID readerId) {
        audit.access(scopeKey, "AUDIT_EXPORTED", readerId, null, table.name());
        StringBuilder out = new StringBuilder("seq,created_at,action,actor_id,subject_user_id,scope,outcome\n");
        jdbc.query("SELECT seq, action, actor_id, subject_user_id, scope, outcome, created_at FROM "
                + table.table() + " WHERE chain_key = ? ORDER BY seq DESC LIMIT " + CSV_LIMIT, rs -> {
            AuditEntryResponse entry = map(rs);
            out.append(entry.seq()).append(',').append(cell(String.valueOf(entry.createdAt()))).append(',')
                    .append(cell(entry.action())).append(',').append(cell(entry.actorId())).append(',')
                    .append(cell(entry.subjectUserId())).append(',').append(cell(entry.scope())).append(',')
                    .append(cell(entry.outcome())).append('\n');
        }, table.chainKey(scopeKey));
        return out.toString();
    }

    private static String cell(String value) {
        if (value == null) {
            return "";
        }
        String safe = !value.isEmpty() && "=+-@\t\r".indexOf(value.charAt(0)) >= 0 ? "'" + value : value;
        return '"' + safe.replace("\"", "\"\"") + '"';
    }

    private List<VerifyResponse> verifyChains(String scopeKey) {
        List<VerifyResponse> results = new ArrayList<>();
        for (ChainTable table : ChainTable.values()) {
            PrivacyChainVerifier.Result result = verifier.verify(table, scopeKey);
            results.add(new VerifyResponse(table.name(), result.intact(), result.entries(),
                    result.brokenAtSeq()));
        }
        return results;
    }

    private static AuditEntryResponse map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new AuditEntryResponse(rs.getLong("seq"), rs.getString("action"),
                rs.getString("actor_id"), rs.getString("subject_user_id"), rs.getString("scope"),
                rs.getString("outcome"),
                rs.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC));
    }
}
