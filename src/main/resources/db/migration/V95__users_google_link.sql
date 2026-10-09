-- Google account linked to an existing institutional account. Google never
-- creates an account and never finds one by e-mail: the `sub` is the identity,
-- the e-mail is only what Google reported when the link was made.
--
-- google_sub / google_email travel together (both set or both null).
-- While a Google account is linked its e-mail is the account's backup address,
-- so when both columns hold a value they are the same address. MySQL checks
-- this on every UPDATE: the columns that the check relates must change in the
-- same write.
--
-- active_google_sub keeps the `sub` unique among active accounts and releases
-- it on deactivation, the same way active_secondary_email does.
--
-- users_audit must carry the real columns: the audit listener copies every
-- mapped field, and the next profile update fails if one is missing.
ALTER TABLE users
    ADD COLUMN google_sub VARCHAR(255) NULL AFTER active_secondary_email,
    ADD COLUMN google_email VARCHAR(255) NULL AFTER google_sub,
    ADD COLUMN active_google_sub VARCHAR(255)
        AS (IF(deleted_at IS NULL, google_sub, NULL)) STORED AFTER google_email,
    ADD UNIQUE KEY uq_users_active_google_sub (active_google_sub),
    ADD CONSTRAINT chk_users_google_pair
        CHECK ((google_sub IS NULL) = (google_email IS NULL)),
    ADD CONSTRAINT chk_users_google_mirror
        CHECK (google_sub IS NULL OR secondary_email IS NULL OR secondary_email = google_email);

ALTER TABLE users_audit
    ADD COLUMN google_sub VARCHAR(255) NULL AFTER secondary_email_verified,
    ADD COLUMN google_email VARCHAR(255) NULL AFTER google_sub;
