package ar.edu.utn.frc.tup.p4.usersservice.privacy.audit;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Verifies chains and truncates an expired prefix, leaving an anchor. */
@Component
public class PrivacyChainVerifier {

    /** Columns read to recompute hashes. */
    private static final String HEAD_COLUMNS =
            "seq, prev_hash, entry_hash, DATE_FORMAT(created_at, "
                    + "'%Y-%m-%d %H:%i:%s.%f') AS ts";

    /** Fixed-width UTC timestamp used for anchors. */
    private static final DateTimeFormatter TS = DateTimeFormatter
            .ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS").withZone(ZoneOffset.UTC);

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Clock. */
    private final Clock clock;

    /**
     * Result of a verification.
     *
     * @param intact      whether every hash and link checked out
     * @param entries     entries examined
     * @param brokenAtSeq first broken sequence number, or null
     */
    public record Result(boolean intact, long entries, Long brokenAtSeq) { }

    /**
     * @param jdbcTemplate JDBC access
     * @param timeSource   clock
     */
    public PrivacyChainVerifier(JdbcTemplate jdbcTemplate, Clock timeSource) {
        this.jdbc = jdbcTemplate;
        this.clock = timeSource;
    }

    /**
     * Recomputes every hash of one chain and checks the links.
     *
     * @param table    chain table
     * @param scopeKey organization id or PLATFORM
     * @return whether the chain is intact, and where it breaks otherwise
     */
    @Transactional(readOnly = true)
    public Result verify(ChainTable table, String scopeKey) {
        String chainKey = table.chainKey(scopeKey);
        String expectedPrev = anchorHash(chainKey);
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT "
                + HEAD_COLUMNS + ", " + String.join(", ", table.columns())
                + " FROM " + table.table() + " WHERE chain_key = ? ORDER BY seq",
                chainKey);
        long previousSeq = -1;
        for (Map<String, Object> row : rows) {
            long seq = ((Number) row.get("seq")).longValue();
            String prev = (String) row.get("prev_hash");
            String recomputed = recompute(chainKey, table, row);
            boolean linked = previousSeq < 0 ? prev.equals(expectedPrev)
                    : seq == previousSeq + 1 && prev.equals(expectedPrev);
            if (!linked || !recomputed.equals(row.get("entry_hash"))) {
                return new Result(false, rows.size(), seq);
            }
            expectedPrev = (String) row.get("entry_hash");
            previousSeq = seq;
        }
        return new Result(true, rows.size(), null);
    }

    /** Truncates entries up to upToSeq (retention expiry), leaving an anchor.
     * @param table    chain table
     * @param scopeKey organization id or PLATFORM
     * @param upToSeq  last sequence number to remove
     * @return how many entries were removed
     */
    @Transactional
    public int truncatePrefix(ChainTable table, String scopeKey, long upToSeq) {
        String chainKey = table.chainKey(scopeKey);
        List<String> hashes = jdbc.queryForList("SELECT entry_hash FROM "
                + table.table() + " WHERE chain_key = ? AND seq = ?",
                String.class, chainKey, upToSeq);
        if (hashes.isEmpty()) {
            return 0;
        }
        jdbc.update("INSERT INTO privacy_chain_anchors (id, chain_key, "
                + "truncated_up_to_seq, anchor_hash, created_at) "
                + "VALUES (?, ?, ?, ?, ?)", UUID.randomUUID().toString(),
                chainKey, upToSeq, hashes.get(0), TS.format(clock.instant()));
        jdbc.execute("SET @privacy_chain_truncate = 1");
        try {
            return jdbc.update("DELETE FROM " + table.table()
                    + " WHERE chain_key = ? AND seq <= ?", chainKey, upToSeq);
        } finally {
            jdbc.execute("SET @privacy_chain_truncate = NULL");
        }
    }

    private static String recompute(String chainKey, ChainTable table,
                                    Map<String, Object> row) {
        long seq = ((Number) row.get("seq")).longValue();
        return new EntryHead(chainKey, seq, (String) row.get("prev_hash"),
                (String) row.get("ts")).hash(valuesOf(table, row));
    }

    private static List<String> valuesOf(ChainTable table, Map<String, Object> row) {
        List<String> values = new ArrayList<>();
        for (String column : table.columns()) {
            Object value = row.get(column);
            values.add(value == null ? null : value.toString());
        }
        return values;
    }

    private String anchorHash(String chainKey) {
        List<String> anchors = jdbc.queryForList("SELECT anchor_hash FROM "
                + "privacy_chain_anchors WHERE chain_key = ? "
                + "ORDER BY truncated_up_to_seq DESC LIMIT 1", String.class, chainKey);
        return anchors.isEmpty() ? PrivacyChainWriter.GENESIS : anchors.get(0);
    }
}
