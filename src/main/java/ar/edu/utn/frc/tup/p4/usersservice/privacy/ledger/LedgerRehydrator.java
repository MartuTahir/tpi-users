package ar.edu.utn.frc.tup.p4.usersservice.privacy.ledger;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyChainWriter;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.local.LocalPrivacyExecutor;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.storage.PrivacyObjectStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * After a restore from an old backup the database may not know erasures that
 * were already carried out. This reads the ledger bucket, puts back the
 * entries the database lacks (same ids, hashes and positions in the chain) and
 * erases again every person that is back in the restored data. It runs before
 * the service accepts traffic.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals"})
@Service
public class LedgerRehydrator {

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Object storage. */
    private final PrivacyObjectStore store;

    /** Reads the entries. */
    private final ObjectMapper mapper;

    /** Erases again. */
    private final LocalPrivacyExecutor local;

    /** Where the entries are. */
    private final LedgerReplicator replicator;

    /** Transactions. */
    private final TransactionTemplate transaction;

    /** Clock. */
    private final Clock clock;

    /**
     * @param jdbcTemplate   JDBC access
     * @param objectStore    object storage
     * @param objectMapper   reads the entries
     * @param executor       erases again
     * @param ledgerReplicator where the entries are
     * @param transactions   transaction manager
     * @param systemClock    clock
     */
    public LedgerRehydrator(JdbcTemplate jdbcTemplate, PrivacyObjectStore objectStore, ObjectMapper objectMapper,
                            LocalPrivacyExecutor executor, LedgerReplicator ledgerReplicator,
                            PlatformTransactionManager transactions, Clock systemClock) {
        this.jdbc = jdbcTemplate;
        this.store = objectStore;
        this.mapper = objectMapper;
        this.local = executor;
        this.replicator = ledgerReplicator;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = systemClock;
    }

    /**
     * Brings the ledger back and erases again who was erased.
     *
     * @return how many people were erased again
     */
    public int rehydrate() {
        int reapplied = 0;
        for (String key : store.list(replicator.bucket(), "ledger/")) {
            JsonNode entry = read(key);
            if (entry == null || exists(entry.path("id").asText())) {
                continue;
            }
            if (!slotTaken(entry)) {
                transaction.executeWithoutResult(tx -> restore(entry));
            }
            UUID userId = UUID.fromString(entry.path("user_id").asText());
            if (local.reapply(userId, uuid(entry, "data_request_id"), uuid(entry, "execution_id"))) {
                reapplied++;
            }
        }
        return reapplied;
    }

    private void restore(JsonNode entry) {
        String chainKey = entry.path("chain_key").asText();
        long seq = entry.path("seq").asLong();
        jdbc.update("INSERT INTO erasure_ledger (id, chain_key, seq, scope_key, user_id, data_request_id, "
                + "execution_id, categories, prev_hash, entry_hash, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, "
                + "?, ?)", entry.path("id").asText(), chainKey, seq, entry.path("scope_key").asText(),
                entry.path("user_id").asText(), text(entry, "data_request_id"), text(entry, "execution_id"),
                text(entry, "categories"), entry.path("prev_hash").asText(), entry.path("entry_hash").asText(),
                LocalDateTime.parse(entry.path("created_at").asText()));
        jdbc.update("INSERT IGNORE INTO privacy_chain_heads (chain_key, last_seq, last_hash, updated_at) "
                + "VALUES (?, 0, ?, ?)", chainKey, PrivacyChainWriter.GENESIS, now());
        jdbc.update("UPDATE privacy_chain_heads SET last_seq = ?, last_hash = ?, updated_at = ? "
                + "WHERE chain_key = ? AND last_seq < ?", seq, entry.path("entry_hash").asText(), now(), chainKey,
                seq);
        jdbc.update("INSERT IGNORE INTO erasure_ledger_replica (entry_id, replicated_at) VALUES (?, ?)",
                entry.path("id").asText(), now());
    }

    /**
     * A different entry may already sit at that position (the database was used after the backup).
     *
     * @param entry the entry read from the bucket
     * @return whether the position is taken
     */
    private boolean slotTaken(JsonNode entry) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM erasure_ledger WHERE chain_key = ? AND seq = ?",
                Integer.class, entry.path("chain_key").asText(), entry.path("seq").asLong());
        return count != null && count > 0;
    }

    private boolean exists(String id) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM erasure_ledger WHERE id = ?", Integer.class, id);
        return count != null && count > 0;
    }

    /**
     * A storage failure propagates (the start is aborted); an unreadable document is skipped.
     *
     * @param key the object key
     * @return the entry, or null when it is missing or unreadable
     */
    private JsonNode read(String key) {
        return store.get(replicator.bucket(), key).map(bytes -> {
            try {
                return mapper.readTree(bytes);
            } catch (java.io.IOException e) {
                return null;
            }
        }).orElse(null);
    }

    private static String text(JsonNode node, String field) {
        return node.hasNonNull(field) ? node.get(field).asText() : null;
    }

    private static UUID uuid(JsonNode node, String field) {
        String value = text(node, field);
        return value == null ? null : UUID.fromString(value);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}
