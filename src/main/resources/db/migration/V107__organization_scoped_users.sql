ALTER TABLE users
    ADD COLUMN organization_id CHAR(36) NULL AFTER id,
    ADD CONSTRAINT fk_users_organization
        FOREIGN KEY (organization_id) REFERENCES organizations (id),
    DROP INDEX uq_users_active_email,
    ADD COLUMN platform_active_email VARCHAR(255)
        AS (IF(organization_id IS NULL AND deleted_at IS NULL, email, NULL)) STORED AFTER active_email,
    ADD UNIQUE KEY uq_users_organization_active_email (organization_id, active_email),
    ADD UNIQUE KEY uq_users_platform_active_email (platform_active_email),
    DROP INDEX uq_users_legajo,
    ADD COLUMN platform_legajo VARCHAR(20)
        AS (IF(organization_id IS NULL, legajo, NULL)) STORED AFTER legajo,
    ADD UNIQUE KEY uq_users_organization_legajo (organization_id, legajo),
    ADD UNIQUE KEY uq_users_platform_legajo (platform_legajo),
    DROP INDEX uq_users_active_secondary_email,
    ADD COLUMN platform_active_secondary_email VARCHAR(255)
        AS (IF(organization_id IS NULL AND deleted_at IS NULL, secondary_email, NULL)) STORED
        AFTER active_secondary_email,
    ADD UNIQUE KEY uq_users_organization_active_secondary_email (organization_id, active_secondary_email),
    ADD UNIQUE KEY uq_users_platform_active_secondary_email (platform_active_secondary_email),
    DROP INDEX uq_users_active_google_sub,
    ADD COLUMN platform_active_google_sub VARCHAR(255)
        AS (IF(organization_id IS NULL AND deleted_at IS NULL, google_sub, NULL)) STORED AFTER active_google_sub,
    ADD UNIQUE KEY uq_users_organization_active_google_sub (organization_id, active_google_sub),
    ADD UNIQUE KEY uq_users_platform_active_google_sub (platform_active_google_sub),
    ADD KEY idx_users_organization_status (organization_id, account_status, deleted_at);

ALTER TABLE users_audit
    ADD COLUMN organization_id CHAR(36) NULL AFTER id;
