-- HU #4076: Store parsed browser and OS families so new-device checks run via
-- indexed EXISTS queries without loading a user's full login history into memory.
-- Columns are NULL on legacy rows written by HU #4068 before this migration;
-- the repository query falls back to exact user_agent matching when browser_family IS NULL.
ALTER TABLE login_history
    ADD COLUMN browser_family VARCHAR(100) NULL,
    ADD COLUMN os_family      VARCHAR(100) NULL,
    ADD KEY idx_login_history_user_device (user_id, browser_family, os_family),
    ADD KEY idx_login_history_user_place  (user_id, country, city);
