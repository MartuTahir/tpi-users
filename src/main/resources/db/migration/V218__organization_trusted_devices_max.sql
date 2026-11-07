-- DEC-56: each organization may set its own maximum of trusted devices per user.
-- NULL means the organization has no value of its own and follows PAR-27. 0 turns the feature off.
-- The bounds repeat TrustedDeviceLimitProvider.MIN/MAX; TrustedDevicesMaxMigrationTest keeps them equal.
ALTER TABLE organizations
    ADD COLUMN trusted_devices_max INT NULL,
    ADD CONSTRAINT chk_organizations_trusted_devices_max
        CHECK (trusted_devices_max IS NULL OR trusted_devices_max BETWEEN 0 AND 10);

-- Who changed the maximum of an organization, from what to what. previous_max NULL: it followed PAR-27.
CREATE TABLE organization_trusted_devices_audit (
    id              CHAR(36) NOT NULL PRIMARY KEY,
    organization_id CHAR(36) NOT NULL,
    actor_user_id   CHAR(36) NOT NULL,
    previous_max    INT NULL,
    next_max        INT NOT NULL,
    trace_id        CHAR(32) NULL,
    request_id      VARCHAR(64) NULL,
    created_at      DATETIME(6) NOT NULL,
    KEY idx_org_trusted_devices_audit_org_time (organization_id, created_at),
    KEY idx_org_trusted_devices_audit_actor_time (actor_user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
