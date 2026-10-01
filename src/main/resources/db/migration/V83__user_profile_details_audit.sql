-- History table for user_profile_details. Mirrors every mapped column of the
-- entity, same pattern as V79 (user_git_provider_links_audit).
CREATE TABLE user_profile_details_audit (
    version                 BIGINT       NOT NULL AUTO_INCREMENT,
    id                      CHAR(36)     NOT NULL,
    user_id                 CHAR(36)     NOT NULL,
    country                 VARCHAR(2)   NULL,
    city                    VARCHAR(100) NULL,
    time_zone               VARCHAR(50)  NULL,
    email_visible_to_course TINYINT(1)   NOT NULL,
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
    lock_version            BIGINT       NOT NULL,
    PRIMARY KEY (version),
    KEY idx_user_profile_details_audit_id_version (id, version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
