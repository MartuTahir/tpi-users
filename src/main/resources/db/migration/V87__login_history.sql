-- HU #4068 - one row per successful login, append-only. `country` and `city`
-- stay NULL until a geolocation source is wired in; the IP is kept so they can
-- be resolved later, also for rows already written.
CREATE TABLE login_history (
    id                      CHAR(36)     NOT NULL PRIMARY KEY,
    user_id                 CHAR(36)     NOT NULL,
    logged_in_at            DATETIME(6)  NOT NULL,
    ip_address              VARCHAR(45)  NOT NULL,
    user_agent              VARCHAR(512) NULL,
    country                 CHAR(2)      NULL,
    city                    VARCHAR(100) NULL,
    created_at              DATETIME(6)  NOT NULL,
    created_user            CHAR(36)     NULL,
    created_service         VARCHAR(100) NULL,
    created_trace_id        CHAR(32)     NULL,
    updated_at              DATETIME(6)  NOT NULL,
    last_updated_user       CHAR(36)     NULL,
    last_updated_service    VARCHAR(100) NULL,
    last_updated_trace_id   CHAR(32)     NULL,
    deleted_at              DATETIME(6)  NULL,
    lock_version            BIGINT       NOT NULL DEFAULT 0,
    -- Serves the paginated "latest first" read of one user's history.
    KEY idx_login_history_user_time (user_id, logged_in_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
