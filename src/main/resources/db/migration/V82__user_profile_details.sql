-- HU #4075 - one extra-info row per user, kept out of the `users` table so
-- the existing profile DTOs (UserMeResponse, ProfileResponse) never change.
CREATE TABLE user_profile_details (
    id                      CHAR(36)     NOT NULL PRIMARY KEY,
    user_id                 CHAR(36)     NOT NULL,
    country                 VARCHAR(2)   NULL,
    city                    VARCHAR(100) NULL,
    time_zone               VARCHAR(50)  NULL,
    email_visible_to_course TINYINT(1)   NOT NULL DEFAULT 0,
    first_access_at         DATETIME(6)  NULL,
    last_access_at          DATETIME(6)  NULL,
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
    UNIQUE KEY uq_user_profile_details_user (user_id),
    KEY idx_user_profile_details_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
