-- HU #4076: store the parsed browser and OS families so the new-device check
-- runs through indexed EXISTS queries instead of loading a user's whole login
-- history into memory.
--
-- Rows written by HU #4068 before this migration hold NULL families, so the
-- backfill below fills them: the device comparison then always applies and a
-- browser auto-update does not look like a new device.
--
-- Keep the CASE rules below in sync with UserAgentNormalizer (same rules, same
-- order): runtime rows derive the families in Java, legacy rows here in SQL.
ALTER TABLE login_history
    ADD COLUMN browser_family VARCHAR(100) NULL,
    ADD COLUMN os_family      VARCHAR(100) NULL,
    ADD KEY idx_login_history_user_device (user_id, browser_family, os_family),
    ADD KEY idx_login_history_user_place  (user_id, country, city);

UPDATE login_history
SET browser_family = CASE
        WHEN user_agent IS NULL OR user_agent REGEXP '^[[:space:]]*$' THEN 'Unknown'
        WHEN LOWER(user_agent) LIKE BINARY '%edg/%' OR LOWER(user_agent) LIKE BINARY '%edgios/%' OR LOWER(user_agent) LIKE BINARY '%edga/%' OR LOWER(user_agent) LIKE BINARY '%edge%' THEN 'Edge'
        WHEN LOWER(user_agent) LIKE BINARY '%opr/%' OR LOWER(user_agent) LIKE BINARY '%opera%' THEN 'Opera'
        WHEN LOWER(user_agent) LIKE BINARY '%firefox/%' OR LOWER(user_agent) LIKE BINARY '%fxios/%' THEN 'Firefox'
        WHEN LOWER(user_agent) LIKE BINARY '%chrome/%' OR LOWER(user_agent) LIKE BINARY '%crios/%' THEN 'Chrome'
        WHEN LOWER(user_agent) LIKE BINARY '%safari/%' THEN 'Safari'
        ELSE 'Other'
    END,
    os_family = CASE
        WHEN user_agent IS NULL OR user_agent REGEXP '^[[:space:]]*$' THEN 'Unknown'
        WHEN LOWER(user_agent) LIKE BINARY '%windows%' THEN 'Windows'
        WHEN LOWER(user_agent) LIKE BINARY '%iphone%' OR LOWER(user_agent) LIKE BINARY '%ipad%' OR LOWER(user_agent) LIKE BINARY '%ipod%' THEN 'iOS'
        WHEN LOWER(user_agent) LIKE BINARY '%mac os x%' OR LOWER(user_agent) LIKE BINARY '%macintosh%' THEN 'Mac OS X'
        WHEN LOWER(user_agent) LIKE BINARY '%android%' THEN 'Android'
        WHEN LOWER(user_agent) LIKE BINARY '%linux%' THEN 'Linux'
        ELSE 'Other'
    END
WHERE browser_family IS NULL;
