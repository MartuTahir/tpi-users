-- DEC-T01/T05/T13/T14 - a versioned Terms and Conditions document. `status`
-- moves DRAFT -> SCHEDULED -> ACTIVE -> RETIRED; nothing is ever physically
-- deleted (DEC-T14), a DRAFT that is withdrawn is soft-deleted instead
-- (`deleted_at`), which also frees its `version_code` for reuse.
CREATE TABLE terms_versions (
    id                    CHAR(36)      NOT NULL PRIMARY KEY,
    version_code          VARCHAR(50)   NOT NULL,
    status                VARCHAR(20)   NOT NULL,
    effective_from        DATETIME(6)   NULL,
    enforcement_date      DATETIME(6)   NULL,
    retired_at            DATETIME(6)   NULL,
    created_at            DATETIME(6)   NOT NULL,
    created_user          CHAR(36)      NULL,
    created_service       VARCHAR(100)  NULL,
    created_trace_id      CHAR(32)      NULL,
    updated_at            DATETIME(6)   NOT NULL,
    last_updated_user     CHAR(36)      NULL,
    last_updated_service  VARCHAR(100)  NULL,
    last_updated_trace_id CHAR(32)      NULL,
    deleted_at            DATETIME(6)   NULL,
    lock_version          BIGINT        NOT NULL DEFAULT 0,
    -- Same idiom as staff_invitations.active_whitelist_entry_id: a generated
    -- column lets a UNIQUE KEY enforce the active-row invariants in the
    -- database itself, as a second line behind the service-level lock.
    active_version_code   VARCHAR(50)   AS (IF(deleted_at IS NULL, version_code, NULL)) STORED,
    active_flag           CHAR(1)       AS (IF(status = 'ACTIVE' AND deleted_at IS NULL, 'Y', NULL)) STORED,
    scheduled_flag        CHAR(1)       AS (IF(status = 'SCHEDULED' AND deleted_at IS NULL, 'Y', NULL)) STORED,
    UNIQUE KEY uq_terms_versions_active_version_code (active_version_code),
    UNIQUE KEY uq_terms_versions_one_active (active_flag),
    UNIQUE KEY uq_terms_versions_one_scheduled (scheduled_flag),
    KEY idx_terms_versions_status (status),
    CONSTRAINT chk_terms_versions_status CHECK (status IN ('DRAFT', 'SCHEDULED', 'ACTIVE', 'RETIRED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
