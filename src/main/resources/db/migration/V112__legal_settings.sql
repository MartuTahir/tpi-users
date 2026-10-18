-- DEC-T12/T16 - single configurable row, same audit column shape as the
-- rest of the service. Grows without touching code: new settings are new
-- columns on this same row.
CREATE TABLE legal_settings (
    id                        CHAR(36)     NOT NULL PRIMARY KEY,
    min_days_between_versions INT          NOT NULL,
    fallback_locale           VARCHAR(10)  NOT NULL,
    created_at                DATETIME(6)  NOT NULL,
    created_user              CHAR(36)     NULL,
    created_service           VARCHAR(100) NULL,
    created_trace_id          CHAR(32)     NULL,
    updated_at                DATETIME(6)  NOT NULL,
    last_updated_user         CHAR(36)     NULL,
    last_updated_service      VARCHAR(100) NULL,
    last_updated_trace_id     CHAR(32)     NULL,
    lock_version              BIGINT       NOT NULL DEFAULT 0
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Singleton row, fixed id so the application can always find it without a
-- scan. 7-day default cooldown; an ADMIN can change it at any time.
INSERT INTO legal_settings (id, min_days_between_versions, fallback_locale, created_at, updated_at, lock_version)
VALUES ('00000000-0000-0000-0000-000000000001', 7, 'es', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), 0);
