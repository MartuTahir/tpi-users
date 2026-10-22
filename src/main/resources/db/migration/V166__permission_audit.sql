-- Append-only record of every change to what someone may do. No foreign keys: it must outlive what it describes.
CREATE TABLE permission_audit (
    id              CHAR(36)     NOT NULL PRIMARY KEY,
    organization_id CHAR(36)     NULL,
    actor_user_id   CHAR(36)     NULL,
    target_user_id  CHAR(36)     NULL,
    pack_id         CHAR(36)     NULL,
    scope           VARCHAR(8)   NOT NULL,
    operation       VARCHAR(60)  NOT NULL,
    detail          VARCHAR(120) NULL,
    version_after   BIGINT       NULL,
    trace_id        VARCHAR(64)  NULL,
    request_id      VARCHAR(64)  NULL,
    created_at      DATETIME(6)  NOT NULL,
    KEY idx_permission_audit_target (target_user_id, created_at),
    KEY idx_permission_audit_pack (pack_id, created_at),
    KEY idx_permission_audit_organization (organization_id, created_at),
    CONSTRAINT chk_permission_audit_scope CHECK (scope IN ('USER', 'PACK'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
