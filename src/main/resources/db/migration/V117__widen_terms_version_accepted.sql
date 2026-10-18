-- DEC-T01 - terms_versions.version_code is VARCHAR(50) (an admin picks it
-- freely), but users.terms_version_accepted was still VARCHAR(20) from
-- before this feature existed: any version code over 20 characters would
-- fail to be recorded as accepted. Widen both the live column and its
-- audit mirror to match.
ALTER TABLE users MODIFY COLUMN terms_version_accepted VARCHAR(50) NULL;
ALTER TABLE users_audit MODIFY COLUMN terms_version_accepted VARCHAR(50) NULL;
