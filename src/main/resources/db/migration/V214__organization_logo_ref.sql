-- Object key of an uploaded organization logo. logo_url keeps holding an
-- external https URL; at most one of the two is set at a time.
ALTER TABLE organizations ADD COLUMN logo_ref VARCHAR(512) NULL;
