-- HU #4076: Store parsed user agent families to allow efficient database EXISTS queries
-- instead of pulling the whole history to memory to parse and evaluate on the fly.
ALTER TABLE login_history
    ADD COLUMN browser_family VARCHAR(100),
    ADD COLUMN os_family VARCHAR(100);
