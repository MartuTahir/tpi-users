-- Privacy audit chains: immutable, hash-chained records of every privacy action, every sensitive read
-- and every state change of a data request. One chain per scope_key (an organization id, or PLATFORM)
-- and per table. UPDATE is always rejected; DELETE is rejected unless the retention job truncates an
-- expired prefix with @privacy_chain_truncate = 1. TRUNCATE is blocked by a foreign key (privacy_chain_guard).
-- Hashes are computed by the application (SHA-256 over a canonical string) and verified daily and on demand.

-- Head of every chain: the last sequence and the last hash. Locked FOR UPDATE to append.
CREATE TABLE privacy_chain_heads (
    chain_key  VARCHAR(80) NOT NULL PRIMARY KEY,
    last_seq   BIGINT      NOT NULL,
    last_hash  CHAR(64)    NOT NULL,
    updated_at DATETIME(6) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Actions: creation, verification, decision, execution, template changes, retention holds, exports...
CREATE TABLE privacy_audit_entries (
    id                 CHAR(36)     NOT NULL PRIMARY KEY,
    chain_key          VARCHAR(80)  NOT NULL,
    seq                BIGINT       NOT NULL,
    scope_key          VARCHAR(36)  NOT NULL,
    action             VARCHAR(64)  NOT NULL,
    actor_type         VARCHAR(16)  NOT NULL,
    actor_id           CHAR(36)     NULL,
    subject_user_id    CHAR(36)     NULL,
    scope              VARCHAR(255) NULL,
    outcome            VARCHAR(16)  NOT NULL,
    details            VARCHAR(1000) NULL,
    justification_id   CHAR(36)     NULL,
    justification_hash CHAR(64)     NULL,
    trace_id           CHAR(32)     NULL,
    request_id         VARCHAR(64)  NULL,
    actor_ip           VARCHAR(64)  NULL,
    actor_user_agent   VARCHAR(255) NULL,
    prev_hash          CHAR(64)     NOT NULL,
    entry_hash         CHAR(64)     NOT NULL,
    created_at         DATETIME(6)  NOT NULL,
    UNIQUE KEY uq_privacy_audit_chain_seq (chain_key, seq),
    KEY idx_privacy_audit_scope_time (scope_key, created_at),
    KEY idx_privacy_audit_actor (actor_id, created_at),
    KEY idx_privacy_audit_subject (subject_user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Sensitive reads: opening a request detail, the inventory, a preview, an export download, a sealed identity.
CREATE TABLE privacy_access_log (
    id               CHAR(36)     NOT NULL PRIMARY KEY,
    chain_key        VARCHAR(80)  NOT NULL,
    seq              BIGINT       NOT NULL,
    scope_key        VARCHAR(36)  NOT NULL,
    action           VARCHAR(64)  NOT NULL,
    actor_type       VARCHAR(16)  NOT NULL,
    actor_id         CHAR(36)     NULL,
    subject_user_id  CHAR(36)     NULL,
    scope            VARCHAR(255) NULL,
    outcome          VARCHAR(16)  NOT NULL,
    trace_id         CHAR(32)     NULL,
    request_id       VARCHAR(64)  NULL,
    actor_ip         VARCHAR(64)  NULL,
    actor_user_agent VARCHAR(255) NULL,
    prev_hash        CHAR(64)     NOT NULL,
    entry_hash       CHAR(64)     NOT NULL,
    created_at       DATETIME(6)  NOT NULL,
    UNIQUE KEY uq_privacy_access_chain_seq (chain_key, seq),
    KEY idx_privacy_access_scope_time (scope_key, created_at),
    KEY idx_privacy_access_actor (actor_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Per-request timeline: what happened to a data request, when and with which role (never admin names to the person).
CREATE TABLE data_request_log (
    id               CHAR(36)     NOT NULL PRIMARY KEY,
    chain_key        VARCHAR(80)  NOT NULL,
    seq              BIGINT       NOT NULL,
    scope_key        VARCHAR(36)  NOT NULL,
    data_request_id  CHAR(36)     NOT NULL,
    event            VARCHAR(64)  NOT NULL,
    from_status      VARCHAR(24)  NULL,
    to_status        VARCHAR(24)  NULL,
    actor_type       VARCHAR(16)  NOT NULL,
    actor_id         CHAR(36)     NULL,
    actor_role       VARCHAR(24)  NOT NULL,
    details          VARCHAR(1000) NULL,
    prev_hash        CHAR(64)     NOT NULL,
    entry_hash       CHAR(64)     NOT NULL,
    created_at       DATETIME(6)  NOT NULL,
    UNIQUE KEY uq_data_request_log_chain_seq (chain_key, seq),
    KEY idx_data_request_log_request (data_request_id, seq)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- TRUNCATE is refused by MySQL on a table that a foreign key references, even when the child is empty.
-- This table stays empty forever; its only job is to make TRUNCATE of the chain tables fail (error 1701).
CREATE TABLE privacy_chain_guard (
    audit_entry_id  CHAR(36) NULL,
    access_entry_id CHAR(36) NULL,
    request_log_id  CHAR(36) NULL,
    head_chain_key  VARCHAR(80) NULL,
    CONSTRAINT fk_privacy_guard_audit FOREIGN KEY (audit_entry_id) REFERENCES privacy_audit_entries (id),
    CONSTRAINT fk_privacy_guard_access FOREIGN KEY (access_entry_id) REFERENCES privacy_access_log (id),
    CONSTRAINT fk_privacy_guard_request_log FOREIGN KEY (request_log_id) REFERENCES data_request_log (id),
    CONSTRAINT fk_privacy_guard_head FOREIGN KEY (head_chain_key) REFERENCES privacy_chain_heads (chain_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Anchor left when the retention job truncates an expired prefix of a chain: only a control hash, no personal
-- data, no term. Verification of a truncated chain starts from it.
CREATE TABLE privacy_chain_anchors (
    id                  CHAR(36)    NOT NULL PRIMARY KEY,
    chain_key           VARCHAR(80) NOT NULL,
    truncated_up_to_seq BIGINT      NOT NULL,
    anchor_hash         CHAR(64)    NOT NULL,
    created_at          DATETIME(6) NOT NULL,
    KEY idx_privacy_chain_anchor (chain_key, truncated_up_to_seq)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

DELIMITER $$

CREATE TRIGGER trg_privacy_audit_entries_no_update BEFORE UPDATE ON privacy_audit_entries
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'privacy_audit_entries is append-only';
END$$

CREATE TRIGGER trg_privacy_audit_entries_no_delete BEFORE DELETE ON privacy_audit_entries
FOR EACH ROW
BEGIN
    IF @privacy_chain_truncate IS NULL OR @privacy_chain_truncate <> 1 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'privacy_audit_entries is append-only';
    END IF;
END$$

CREATE TRIGGER trg_privacy_access_log_no_update BEFORE UPDATE ON privacy_access_log
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'privacy_access_log is append-only';
END$$

CREATE TRIGGER trg_privacy_access_log_no_delete BEFORE DELETE ON privacy_access_log
FOR EACH ROW
BEGIN
    IF @privacy_chain_truncate IS NULL OR @privacy_chain_truncate <> 1 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'privacy_access_log is append-only';
    END IF;
END$$

CREATE TRIGGER trg_data_request_log_no_update BEFORE UPDATE ON data_request_log
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'data_request_log is append-only';
END$$

CREATE TRIGGER trg_data_request_log_no_delete BEFORE DELETE ON data_request_log
FOR EACH ROW
BEGIN
    IF @privacy_chain_truncate IS NULL OR @privacy_chain_truncate <> 1 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'data_request_log is append-only';
    END IF;
END$$

DELIMITER ;
