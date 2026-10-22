ALTER TABLE users
    ADD KEY idx_users_email_scope_lookup (email, deleted_at, organization_id),
    ADD KEY idx_users_organization_google_sub (organization_id, google_sub);

ALTER TABLE email_whitelist
    ADD KEY idx_whitelist_organization_email (organization_id, email, deleted_at);

ALTER TABLE whitelist_requests
    ADD KEY idx_whitelist_requests_organization_email (organization_id, requested_email, status);

ALTER TABLE user_git_provider_links
    ADD KEY idx_git_provider_links_organization_user (organization_id, user_id, deleted_at);
