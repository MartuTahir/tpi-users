package ar.edu.utn.frc.tup.p4.usersservice.privacy.ledger;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.storage.PrivacyObjectStore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Copies the erasure ledger to the ledger bucket, one object per entry, so
 * that a restore from an old backup can erase again whoever was already
 * erased. The entries hold ids, hashes and category codes, nothing personal
 * beyond the user id.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals", "PMD.AvoidFieldNameMatchingMethodName",
        "PMD.AvoidInstantiatingObjectsInLoops"})
@Service
public class LedgerReplicator {

    /** Entries uploaded per run. */
    private static final int BATCH = 200;

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** Object storage. */
    private final PrivacyObjectStore store;

    /** Serializer. */
    private final ObjectMapper mapper;

    /** Clock. */
    private final Clock clock;

    /** Ledger bucket. */
    private final String bucket;

    /**
     * @param jdbcTemplate JDBC access
     * @param objectStore  object storage
     * @param objectMapper serializer
     * @param systemClock  clock
     * @param ledgerBucket ledger bucket
     */
    public LedgerReplicator(JdbcTemplate jdbcTemplate, PrivacyObjectStore objectStore,
                            ObjectMapper objectMapper, Clock systemClock,
                            @Value("${users.privacy.ledger.bucket:users-privacy-ledger}") String ledgerBucket) {
        this.jdbc = jdbcTemplate;
        this.store = objectStore;
        this.mapper = objectMapper;
        this.clock = systemClock;
        this.bucket = ledgerBucket;
    }

    /** @return the ledger bucket */
    public String bucket() {
        return bucket;
    }

    /**
     * @param chainKey chain key of the entry
     * @param seq      sequence number in the chain
     * @return the object key of the entry
     */
    public static String objectKey(String chainKey, long seq) {
        return String.format("ledger/%s/%012d.json", chainKey, seq);
    }

    /**
     * Uploads the entries that were not copied yet, oldest first.
     *
     * @return how many were uploaded
     */
    public int replicate() {
        List<Map<String, Object>> pending = jdbc.queryForList("SELECT l.* FROM erasure_ledger l LEFT JOIN "
                + "erasure_ledger_replica r ON r.entry_id = l.id WHERE r.entry_id IS NULL "
                + "ORDER BY l.chain_key, l.seq LIMIT " + BATCH);
        for (Map<String, Object> entry : pending) {
            Map<String, Object> document = new LinkedHashMap<>();
            for (String column : List.of("id", "chain_key", "seq", "scope_key", "user_id", "data_request_id",
                    "execution_id", "categories", "prev_hash", "entry_hash")) {
                document.put(column, entry.get(column));
            }
            document.put("created_at", entry.get("created_at").toString());
            try {
                store.put(bucket, objectKey((String) entry.get("chain_key"), ((Number) entry.get("seq")).longValue()),
                        mapper.writeValueAsString(document).getBytes(StandardCharsets.UTF_8), "application/json");
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("Cannot serialize a ledger entry", e);
            }
            jdbc.update("INSERT IGNORE INTO erasure_ledger_replica (entry_id, replicated_at) VALUES (?, ?)",
                    entry.get("id"), LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
        }
        return pending.size();
    }
}
