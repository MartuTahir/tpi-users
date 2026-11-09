-- Access export: the part each service uploaded and the ZIP built from them (kept 7 days).
CREATE TABLE privacy_export_parts (
    execution_id CHAR(36)    NOT NULL,
    service      VARCHAR(40) NOT NULL,
    object_key   VARCHAR(200) NOT NULL,
    sha256       CHAR(64)    NOT NULL,
    size_bytes   BIGINT      NOT NULL,
    stored_at    DATETIME(6) NOT NULL,
    PRIMARY KEY (execution_id, service)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE privacy_exports (
    data_request_id CHAR(36)    NOT NULL PRIMARY KEY,
    execution_id    CHAR(36)    NOT NULL,
    object_key      VARCHAR(200) NOT NULL,
    sha256          CHAR(64)    NOT NULL,
    size_bytes      BIGINT      NOT NULL,
    created_at      DATETIME(6) NOT NULL,
    expires_at      DATETIME(6) NOT NULL,
    downloaded_at   DATETIME(6) NULL,
    deleted_at      DATETIME(6) NULL,
    KEY idx_privacy_exports_expiry (expires_at, deleted_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
