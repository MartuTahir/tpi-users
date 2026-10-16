-- TOTP second factor. The secret is stored ENCRYPTED (AES-GCM, see SecretCipher):
-- the server must recompute codes, so it cannot be hashed. Nothing is deleted:
-- disabling sets disabled_at, and the generated column releases the user so a
-- new enrolment can be created. No FK to users, like the other auth tables.
-- These tables are not audited on purpose: an audit copy would duplicate the
-- ciphertext into a second table.
CREATE TABLE user_totp (
    id                      CHAR(36)       NOT NULL PRIMARY KEY,
    user_id                 CHAR(36)       NOT NULL,
    secret_ciphertext       VARBINARY(64)  NOT NULL,
    nonce                   VARBINARY(12)  NOT NULL,
    key_version             INT            NOT NULL DEFAULT 1,
    status                  VARCHAR(16)    NOT NULL,
    last_used_step          BIGINT         NOT NULL DEFAULT 0,
    confirmed_at            DATETIME(6)    NULL,
    disabled_at             DATETIME(6)    NULL,
    active_user_id          CHAR(36)
        AS (IF(disabled_at IS NULL, user_id, NULL)) STORED,
    created_at              DATETIME(6)    NOT NULL,
    created_user            CHAR(36)       NULL,
    created_service         VARCHAR(100)   NULL,
    created_trace_id        CHAR(32)       NULL,
    updated_at              DATETIME(6)    NOT NULL,
    last_updated_user       CHAR(36)       NULL,
    last_updated_service    VARCHAR(100)   NULL,
    last_updated_trace_id   CHAR(32)       NULL,
    lock_version            BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_user_totp_active_user UNIQUE (active_user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- One row per recovery code. code_hash is a keyed HMAC, never the code.
-- used_at is set when a code is consumed OR retired (regenerated, or TOTP
-- disabled); rows are never deleted.
CREATE TABLE user_recovery_code (
    id                      CHAR(36)       NOT NULL PRIMARY KEY,
    user_id                 CHAR(36)       NOT NULL,
    code_hash               CHAR(64)       NOT NULL,
    used_at                 DATETIME(6)    NULL,
    created_at              DATETIME(6)    NOT NULL,
    created_user            CHAR(36)       NULL,
    created_service         VARCHAR(100)   NULL,
    created_trace_id        CHAR(32)       NULL,
    updated_at              DATETIME(6)    NOT NULL,
    last_updated_user       CHAR(36)       NULL,
    last_updated_service    VARCHAR(100)   NULL,
    last_updated_trace_id   CHAR(32)       NULL,
    lock_version            BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_user_recovery_code_user_hash UNIQUE (user_id, code_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
