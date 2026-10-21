-- DEC-T15 - tracks the newest version an "entendido"/dismiss was recorded
-- for (scenario 4a), so the fallback banner does not reappear on every
-- request once a user has acknowledged it.
ALTER TABLE users ADD COLUMN terms_last_seen_version VARCHAR(50) NULL;
ALTER TABLE users_audit ADD COLUMN terms_last_seen_version VARCHAR(50) NULL;
