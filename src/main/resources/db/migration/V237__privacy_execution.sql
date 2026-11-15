-- Execution of approved data requests: the orchestrator opens an execution (a snapshot of the services expected to
-- answer and of the terms applied), services answer once per (execution, user, service, phase), the closer decides.
CREATE TABLE privacy_executions (
    id                    CHAR(36)     NOT NULL PRIMARY KEY,
    data_request_id       CHAR(36)     NOT NULL,
    user_id               CHAR(36)     NOT NULL,
    scope_key             VARCHAR(36)  NOT NULL,
    type                  VARCHAR(20)  NOT NULL,
    status                VARCHAR(24)  NOT NULL,
    supersedes_id         CHAR(36)     NULL,
    expected_services     VARCHAR(400) NOT NULL,
    pending_integration   VARCHAR(400) NULL,
    applied_terms         VARCHAR(4000) NULL,
    holds_placing         BOOLEAN      NOT NULL DEFAULT FALSE,
    resend_count          INT          NOT NULL DEFAULT 0,
    last_sent_at          DATETIME(6)  NULL,
    opened_by             CHAR(36)     NULL,
    opened_at             DATETIME(6)  NOT NULL,
    closed_at             DATETIME(6)  NULL,
    KEY idx_privacy_executions_request (data_request_id),
    KEY idx_privacy_executions_status (status, last_sent_at),
    KEY idx_privacy_executions_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE privacy_execution_responses (
    execution_id CHAR(36)    NOT NULL,
    user_id      CHAR(36)    NOT NULL,
    service      VARCHAR(40) NOT NULL,
    phase        VARCHAR(16) NOT NULL,
    status       VARCHAR(24) NOT NULL,
    counts       VARCHAR(1000) NULL,
    event_id     CHAR(36)    NULL,
    received_at  DATETIME(6) NOT NULL,
    PRIMARY KEY (execution_id, user_id, service, phase)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- The identity of an erased person, sealed (AES-GCM, PRIVACY_SEAL_KEY) until retain_until (category C term).
CREATE TABLE user_identity_sealed (
    user_id      CHAR(36)       NOT NULL PRIMARY KEY,
    scope_key    VARCHAR(36)    NOT NULL,
    ciphertext   VARBINARY(4096) NOT NULL,
    nonce        VARBINARY(16)  NOT NULL,
    key_version  INT            NOT NULL,
    retain_until DATETIME(6)    NOT NULL,
    sealed_at    DATETIME(6)    NOT NULL,
    KEY idx_user_identity_sealed_retain (retain_until)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Ledger of erasures, hash-chained like the audit chains. A restore re-applies them (LedgerRehydrator).
CREATE TABLE erasure_ledger (
    id              CHAR(36)    NOT NULL PRIMARY KEY,
    chain_key       VARCHAR(80) NOT NULL,
    seq             BIGINT      NOT NULL,
    scope_key       VARCHAR(36) NOT NULL,
    user_id         CHAR(36)    NOT NULL,
    data_request_id CHAR(36)    NULL,
    execution_id    CHAR(36)    NULL,
    categories      VARCHAR(40) NULL,
    prev_hash       CHAR(64)    NOT NULL,
    entry_hash      CHAR(64)    NOT NULL,
    created_at      DATETIME(6) NOT NULL,
    UNIQUE KEY uq_erasure_ledger_chain_seq (chain_key, seq),
    KEY idx_erasure_ledger_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

ALTER TABLE privacy_chain_guard
    ADD COLUMN ledger_entry_id CHAR(36) NULL,
    ADD CONSTRAINT fk_privacy_guard_ledger FOREIGN KEY (ledger_entry_id) REFERENCES erasure_ledger (id);

DELIMITER $$

CREATE TRIGGER trg_erasure_ledger_no_update BEFORE UPDATE ON erasure_ledger
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'erasure_ledger is append-only';
END$$

CREATE TRIGGER trg_erasure_ledger_no_delete BEFORE DELETE ON erasure_ledger
FOR EACH ROW
BEGIN
    IF @privacy_chain_truncate IS NULL OR @privacy_chain_truncate <> 1 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'erasure_ledger is append-only';
    END IF;
END$$

DELIMITER ;

-- Retention holds: PLACING until every expected service acknowledged, then ACTIVE; erasure waits while PLACING.
CREATE TABLE retention_holds (
    id            CHAR(36)    NOT NULL PRIMARY KEY,
    user_id       CHAR(36)    NOT NULL,
    scope_key     VARCHAR(36) NOT NULL,
    reason_code   VARCHAR(40) NOT NULL,
    justification_id CHAR(36) NULL,
    status        VARCHAR(16) NOT NULL,
    expected_services VARCHAR(400) NOT NULL,
    placed_by     CHAR(36)    NOT NULL,
    placed_at     DATETIME(6) NOT NULL,
    activated_at  DATETIME(6) NULL,
    released_at   DATETIME(6) NULL,
    KEY idx_retention_holds_user (user_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE retention_hold_acks (
    hold_id     CHAR(36)    NOT NULL,
    service     VARCHAR(40) NOT NULL,
    hold_event  VARCHAR(16) NOT NULL,
    received_at DATETIME(6) NOT NULL,
    PRIMARY KEY (hold_id, service, hold_event)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Objections (per function) and the single source of truth of the AI transfer consent.
CREATE TABLE privacy_objections (
    user_id       CHAR(36)    NOT NULL,
    function_code VARCHAR(40) NOT NULL,
    active        BOOLEAN     NOT NULL,
    updated_at    DATETIME(6) NOT NULL,
    PRIMARY KEY (user_id, function_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE ai_transfer_consents (
    user_id     CHAR(36)    NOT NULL PRIMARY KEY,
    granted     BOOLEAN     NOT NULL,
    updated_at  DATETIME(6) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Category B rows are dissociated (random user id, no equivalence table) and carry a purge date.
ALTER TABLE login_history ADD COLUMN purge_after DATETIME(6) NULL;
ALTER TABLE user_profile_details_audit ADD COLUMN purge_after DATETIME(6) NULL;
