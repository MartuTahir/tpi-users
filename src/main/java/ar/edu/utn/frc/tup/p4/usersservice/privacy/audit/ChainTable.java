package ar.edu.utn.frc.tup.p4.usersservice.privacy.audit;

import java.util.List;

/** The three hash-chained privacy tables and the payload columns each hashes. */
@SuppressWarnings({"PMD.AvoidDuplicateLiterals"})
public enum ChainTable {
    /** Privacy actions (creation, decision, execution, template changes...). */
    AUDIT("privacy_audit_entries", "audit", List.of(
            "scope_key", "action", "actor_type", "actor_id", "subject_user_id",
            "scope", "outcome", "details", "justification_id",
            "justification_hash", "trace_id", "request_id", "actor_ip",
            "actor_user_agent")),
    /** Sensitive reads (request detail, inventory, export download, reveal). */
    ACCESS("privacy_access_log", "access", List.of(
            "scope_key", "action", "actor_type", "actor_id", "subject_user_id",
            "scope", "outcome", "trace_id", "request_id", "actor_ip",
            "actor_user_agent")),
    /** Per-request timeline. */
    REQUEST_LOG("data_request_log", "request", List.of(
            "scope_key", "data_request_id", "event", "from_status",
            "to_status", "actor_type", "actor_id", "actor_role", "details")),
    /** Erasures, replayed after a restore. */
    LEDGER("erasure_ledger", "ledger", List.of(
            "scope_key", "user_id", "data_request_id", "execution_id", "categories"));

    /** SQL table name. */
    private final String tableName;

    /** Prefix of the chain key. */
    private final String prefix;

    /** Payload columns, in hashing order. */
    private final List<String> payloadColumns;

    ChainTable(String name, String keyPrefix, List<String> payload) {
        this.tableName = name;
        this.prefix = keyPrefix;
        this.payloadColumns = payload;
    }

    /** @return the SQL table name */
    public String table() {
        return tableName;
    }

    /**
     * @param scopeKey organization id or PLATFORM
     * @return the chain key stored in the heads table
     */
    public String chainKey(String scopeKey) {
        return prefix + ":" + scopeKey;
    }

    /** @return the payload columns in hashing order */
    public List<String> columns() {
        return payloadColumns;
    }
}
