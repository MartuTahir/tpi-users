-- Backup address. It is not a login id. The generated column keeps the
-- address unique among active accounts and releases it on deactivation.
-- users_audit must carry the real columns: the audit listener copies every
-- mapped field, and the next profile update fails if one is missing.
ALTER TABLE users
    ADD COLUMN secondary_email VARCHAR(255) NULL AFTER email,
    ADD COLUMN secondary_email_verified BOOLEAN NOT NULL DEFAULT FALSE AFTER secondary_email,
    ADD COLUMN active_secondary_email VARCHAR(255)
        AS (IF(deleted_at IS NULL, secondary_email, NULL)) STORED AFTER secondary_email_verified,
    ADD UNIQUE KEY uq_users_active_secondary_email (active_secondary_email);

ALTER TABLE users_audit
    ADD COLUMN secondary_email VARCHAR(255) NULL AFTER email,
    ADD COLUMN secondary_email_verified BOOLEAN NOT NULL DEFAULT FALSE AFTER secondary_email;
