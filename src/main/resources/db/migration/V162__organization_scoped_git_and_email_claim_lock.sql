ALTER TABLE user_git_provider_links
    ADD COLUMN organization_id CHAR(36) NULL AFTER id,
    ADD CONSTRAINT fk_git_provider_links_organization
        FOREIGN KEY (organization_id) REFERENCES organizations (id),
    DROP INDEX uq_git_link_active_provider_account,
    ADD COLUMN platform_active_provider_account VARCHAR(150)
        AS (IF(organization_id IS NULL AND deleted_at IS NULL,
               CONCAT(provider, ':', external_user_id), NULL)) STORED AFTER active_provider_account,
    ADD UNIQUE KEY uq_git_link_organization_active_provider_account
        (organization_id, active_provider_account),
    ADD UNIQUE KEY uq_git_link_platform_active_provider_account (platform_active_provider_account);

ALTER TABLE user_git_provider_links_audit
    ADD COLUMN organization_id CHAR(36) NULL AFTER id;

CREATE TABLE user_email_scope_locks (
    email VARCHAR(255) NOT NULL PRIMARY KEY
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
