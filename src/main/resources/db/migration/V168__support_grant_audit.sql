CREATE TABLE support_grant_audit (
    id                 CHAR(36)    NOT NULL PRIMARY KEY,
    support_grant_id   CHAR(36)    NOT NULL,
    organization_id    CHAR(36)    NOT NULL,
    actor_user_id      CHAR(36)    NOT NULL,
    action             VARCHAR(16) NOT NULL,
    recorded_at        DATETIME(6) NOT NULL,
    trace_id           CHAR(32)    NULL,
    request_id         VARCHAR(64) NULL,
    KEY idx_support_grant_audit_grant_time (support_grant_id, recorded_at),
    KEY idx_support_grant_audit_org_time (organization_id, recorded_at),
    CONSTRAINT fk_support_grant_audit_grant FOREIGN KEY (support_grant_id) REFERENCES support_grants (id),
    CONSTRAINT fk_support_grant_audit_organization FOREIGN KEY (organization_id) REFERENCES organizations (id),
    CONSTRAINT fk_support_grant_audit_actor FOREIGN KEY (actor_user_id) REFERENCES users (id),
    CONSTRAINT chk_support_grant_audit_action CHECK (action IN ('CREATED', 'USED', 'REVOKED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
