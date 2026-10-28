ALTER TABLE email_whitelist
    ADD COLUMN organization_id CHAR(36) NULL AFTER id,
    ADD CONSTRAINT fk_email_whitelist_organization
        FOREIGN KEY (organization_id) REFERENCES organizations (id),
    DROP INDEX uq_whitelist_active_email,
    ADD COLUMN platform_active_email VARCHAR(255)
        AS (IF(organization_id IS NULL AND deleted_at IS NULL, email, NULL)) STORED AFTER active_email,
    ADD UNIQUE KEY uq_whitelist_organization_active_email (organization_id, active_email),
    ADD UNIQUE KEY uq_whitelist_platform_active_email (platform_active_email);

ALTER TABLE email_whitelist_audit
    ADD COLUMN organization_id CHAR(36) NULL AFTER id;

ALTER TABLE whitelist_requests
    ADD COLUMN organization_id CHAR(36) NULL AFTER id,
    ADD CONSTRAINT fk_whitelist_requests_organization
        FOREIGN KEY (organization_id) REFERENCES organizations (id),
    DROP INDEX uq_whitelist_request_pending,
    ADD COLUMN platform_pending_email VARCHAR(255)
        AS (IF(organization_id IS NULL AND status = 'PENDING', requested_email, NULL)) STORED
        AFTER pending_email,
    ADD UNIQUE KEY uq_whitelist_requests_organization_pending (organization_id, pending_email),
    ADD UNIQUE KEY uq_whitelist_requests_platform_pending (platform_pending_email);

ALTER TABLE whitelist_requests_audit
    ADD COLUMN organization_id CHAR(36) NULL AFTER id;

ALTER TABLE staff_invitations
    ADD COLUMN organization_id CHAR(36) NULL AFTER id,
    ADD CONSTRAINT fk_staff_invitations_organization
        FOREIGN KEY (organization_id) REFERENCES organizations (id),
    ADD KEY idx_staff_invitations_organization_email (organization_id, email, state);

ALTER TABLE staff_invitations_audit
    ADD COLUMN organization_id CHAR(36) NULL AFTER id;
