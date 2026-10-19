-- Platform-wide switches an ADMIN changes at runtime. One row, one column for
-- now: git_link_required says whether a student must link a Git provider to
-- finish onboarding. The default keeps today's behavior.
CREATE TABLE platform_settings (
    id                      CHAR(36)     NOT NULL PRIMARY KEY,
    git_link_required       BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at              DATETIME(6)  NOT NULL,
    created_user            CHAR(36)     NULL,
    created_service         VARCHAR(100) NULL,
    created_trace_id        CHAR(32)     NULL,
    updated_at              DATETIME(6)  NOT NULL,
    last_updated_user       CHAR(36)     NULL,
    last_updated_service    VARCHAR(100) NULL,
    last_updated_trace_id   CHAR(32)     NULL,
    lock_version            BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT ck_platform_settings_single_row CHECK (id = '00000000-0000-0000-0000-000000000001')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- The single row; PlatformSettings.ID points at it and the CHECK above keeps it the only one.
INSERT INTO platform_settings (id, git_link_required, created_at, updated_at, lock_version)
VALUES ('00000000-0000-0000-0000-000000000001', TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), 0);

CREATE TABLE platform_settings_audit (
    version                 BIGINT       NOT NULL AUTO_INCREMENT,
    id                      CHAR(36)     NOT NULL,
    git_link_required       BOOLEAN      NOT NULL,
    created_at              DATETIME(6)  NOT NULL,
    created_user            CHAR(36)     NULL,
    created_service         VARCHAR(100) NULL,
    created_trace_id        CHAR(32)     NULL,
    updated_at              DATETIME(6)  NOT NULL,
    last_updated_user       CHAR(36)     NULL,
    last_updated_service    VARCHAR(100) NULL,
    last_updated_trace_id   CHAR(32)     NULL,
    lock_version            BIGINT       NOT NULL,
    PRIMARY KEY (version),
    KEY idx_platform_settings_audit_id_version (id, version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
