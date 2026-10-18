-- DEC-T13 - same pattern as users/users_audit: one row per previous state,
-- written by AuditHibernateListener before each update. The three generated
-- invariant columns of terms_versions are database-only and are never mapped
-- as JPA properties, so they are not copied here.
CREATE TABLE terms_versions_audit (
    version               BIGINT       NOT NULL AUTO_INCREMENT,
    id                    CHAR(36)     NOT NULL,
    version_code          VARCHAR(50)  NOT NULL,
    status                VARCHAR(20)  NOT NULL,
    effective_from        DATETIME(6)  NULL,
    enforcement_date      DATETIME(6)  NULL,
    retired_at            DATETIME(6)  NULL,
    created_at            DATETIME(6)  NOT NULL,
    created_user          CHAR(36)     NULL,
    created_service       VARCHAR(100) NULL,
    created_trace_id      CHAR(32)     NULL,
    updated_at            DATETIME(6)  NOT NULL,
    last_updated_user     CHAR(36)     NULL,
    last_updated_service  VARCHAR(100) NULL,
    last_updated_trace_id CHAR(32)     NULL,
    deleted_at            DATETIME(6)  NULL,
    lock_version          BIGINT       NOT NULL,
    PRIMARY KEY (version),
    KEY idx_terms_versions_audit_id_version (id, version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
