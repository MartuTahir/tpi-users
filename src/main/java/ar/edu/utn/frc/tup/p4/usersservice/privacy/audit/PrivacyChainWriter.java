package ar.edu.utn.frc.tup.p4.usersservice.privacy.audit;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Appends to the hash-chained privacy tables. Always joins the caller's
 * transaction: the entry, the state change and the outbox event commit or
 * roll back together.
 */
@Component
public class PrivacyChainWriter {

    /** Hash that precedes the first entry of every chain. */
    public static final String GENESIS = "0".repeat(64);

    /** Initial capacity of the INSERT statement builder. */
    private static final int INITIAL_SQL = 512;

    /** Fixed-width UTC timestamp, written and hashed identically. */
    private static final DateTimeFormatter TS = DateTimeFormatter
            .ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS").withZone(ZoneOffset.UTC);

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Clock, injectable for tests. */
    private final Clock clock;

    /**
     * @param jdbcTemplate JDBC access
     * @param timeSource   clock
     */
    public PrivacyChainWriter(JdbcTemplate jdbcTemplate, Clock timeSource) {
        this.jdbc = jdbcTemplate;
        this.clock = timeSource;
    }

    /**
     * Appends one entry to the chain of {@code scopeKey}.
     *
     * @param table    which chain table
     * @param scopeKey organization id, or PLATFORM
     * @param payload  column values (strings or null); missing columns are null
     * @return the id of the new entry
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public String append(ChainTable table, String scopeKey,
                         Map<String, String> payload) {
        String chainKey = table.chainKey(scopeKey);
        jdbc.update("INSERT IGNORE INTO privacy_chain_heads "
                + "(chain_key, last_seq, last_hash, updated_at) VALUES (?, 0, ?, ?)",
                chainKey, GENESIS, TS.format(clock.instant()));
        Map<String, Object> head = jdbc.queryForMap(
                "SELECT last_seq, last_hash FROM privacy_chain_heads "
                        + "WHERE chain_key = ? FOR UPDATE", chainKey);
        long seq = ((Number) head.get("last_seq")).longValue() + 1;
        String prev = (String) head.get("last_hash");
        String createdAt = TS.format(clock.instant());
        List<String> values = new ArrayList<>();
        for (String column : table.columns()) {
            values.add("scope_key".equals(column) ? scopeKey : payload.get(column));
        }
        String hash = new EntryHead(chainKey, seq, prev, createdAt).hash(values);
        String id = UUID.randomUUID().toString();
        StringBuilder sql = new StringBuilder(INITIAL_SQL).append("INSERT INTO ").append(table.table())
                .append(" (id, chain_key, seq, prev_hash, entry_hash, created_at");
        StringBuilder marks = new StringBuilder("?, ?, ?, ?, ?, ?");
        List<Object> args = new ArrayList<>(List.of(id, chainKey, seq, prev, hash, createdAt));
        for (int i = 0; i < values.size(); i++) {
            sql.append(", ").append(table.columns().get(i));
            marks.append(", ?");
            args.add(values.get(i));
        }
        jdbc.update(sql.append(") VALUES (").append(marks).append(')').toString(),
                args.toArray());
        jdbc.update("UPDATE privacy_chain_heads SET last_seq = ?, last_hash = ?, "
                + "updated_at = ? WHERE chain_key = ?", seq, hash, createdAt, chainKey);
        return id;
    }

}
