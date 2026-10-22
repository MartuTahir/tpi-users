-- A draft no longer carries a version number: the admin gives it when scheduling, so two drafts
-- can never reserve numbers between them and leave a gap in the sequence. Only DRAFT rows can hold
-- NULL; the generated active_version_code stays NULL for them, which the UNIQUE key allows.
ALTER TABLE terms_versions MODIFY version_code VARCHAR(50) NULL;
ALTER TABLE terms_versions_audit MODIFY version_code VARCHAR(50) NULL;
