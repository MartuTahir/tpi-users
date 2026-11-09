-- Erasure batches (F5): preview, two approvals, quarantine, execution one person at a time.
CREATE TABLE data_batches (
    id               CHAR(36)    NOT NULL PRIMARY KEY,
    number           VARCHAR(24) NOT NULL,
    scope_key        VARCHAR(36) NOT NULL,
    kind             VARCHAR(16) NOT NULL,
    status           VARCHAR(20) NOT NULL,
    created_by       CHAR(36)    NOT NULL,
    created_at       DATETIME(6) NOT NULL,
    reason_id        CHAR(36)    NULL,
    quarantine_until DATETIME(6) NULL,
    executed_at      DATETIME(6) NULL,
    UNIQUE KEY uq_data_batches_number (number),
    KEY idx_data_batches_scope (scope_key, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE data_batch_members (
    batch_id   CHAR(36)    NOT NULL,
    user_id    CHAR(36)    NOT NULL,
    status     VARCHAR(16) NOT NULL,
    request_id CHAR(36)    NULL,
    detail     VARCHAR(80) NULL,
    PRIMARY KEY (batch_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE data_batch_approvals (
    batch_id    CHAR(36)    NOT NULL,
    approver_id CHAR(36)    NOT NULL,
    approved_at DATETIME(6) NOT NULL,
    PRIMARY KEY (batch_id, approver_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Inactivity (F5): a delivered warning must expire before the account can enter an erasure batch.
CREATE TABLE inactivity_warnings (
    id              CHAR(36)    NOT NULL PRIMARY KEY,
    user_id         CHAR(36)    NOT NULL,
    scope_key       VARCHAR(36) NOT NULL,
    issued_by       CHAR(36)    NOT NULL,
    issued_at       DATETIME(6) NOT NULL,
    expires_at      DATETIME(6) NOT NULL,
    delivery_status VARCHAR(12) NULL,
    status          VARCHAR(12) NOT NULL,
    KEY idx_inactivity_warnings_user (user_id, status),
    KEY idx_inactivity_warnings_scope (scope_key, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
