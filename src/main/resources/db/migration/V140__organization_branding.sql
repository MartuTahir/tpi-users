ALTER TABLE organizations
    ADD COLUMN display_name VARCHAR(160) NULL;

CREATE TABLE organization_branding_audit (
    id              CHAR(36) NOT NULL PRIMARY KEY,
    organization_id CHAR(36) NOT NULL,
    actor_user_id   CHAR(36) NOT NULL,
    previous_branding JSON NOT NULL,
    next_branding     JSON NOT NULL,
    trace_id        CHAR(32) NULL,
    request_id      VARCHAR(64) NULL,
    created_at      DATETIME(6) NOT NULL,
    KEY idx_org_branding_audit_org_time (organization_id, created_at),
    KEY idx_org_branding_audit_actor_time (actor_user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
