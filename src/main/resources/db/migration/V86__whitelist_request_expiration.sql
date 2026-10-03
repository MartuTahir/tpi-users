ALTER TABLE whitelist_requests
    ADD COLUMN expires_at DATETIME(6) NULL;

ALTER TABLE whitelist_requests_audit
    ADD COLUMN expires_at DATETIME(6) NULL;

-- The rollout policy is deterministic; runtime TTL changes affect new requests only.
UPDATE whitelist_requests
SET expires_at = DATE_ADD(created_at, INTERVAL 7 DAY);

UPDATE whitelist_requests_audit
SET expires_at = DATE_ADD(created_at, INTERVAL 7 DAY);

ALTER TABLE whitelist_requests
    MODIFY COLUMN expires_at DATETIME(6) NOT NULL,
    ADD KEY idx_whitelist_requests_due (status, expires_at);

ALTER TABLE whitelist_requests_audit
    MODIFY COLUMN expires_at DATETIME(6) NOT NULL;
