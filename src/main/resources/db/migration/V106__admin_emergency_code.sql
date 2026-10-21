-- Separate from ordinary TOTP recovery codes. No credential appears in audit events.
-- Auth tables intentionally have no FK to users. Historical rows are retained.
CREATE TABLE admin_emergency_code (
    id CHAR(36) NOT NULL PRIMARY KEY,
    user_id CHAR(36) NOT NULL,
    code_hash CHAR(64) NOT NULL,
    issued_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    used_at DATETIME(6) NULL,
    retired_at DATETIME(6) NULL,
    active_user_id CHAR(36)
        AS (IF(used_at IS NULL AND retired_at IS NULL, user_id, NULL)) STORED,
    CONSTRAINT uq_admin_emergency_active UNIQUE (active_user_id),
    CONSTRAINT uq_admin_emergency_hash UNIQUE (user_id, code_hash),
    INDEX ix_admin_emergency_owner (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
