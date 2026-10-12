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
        WHEN user_agent IS NULL OR TRIM(user_agent) = '' THEN 'Unknown'
        WHEN LOWER(user_agent) LIKE '%edg/%' OR LOWER(user_agent) LIKE '%edgios/%' OR LOWER(user_agent) LIKE '%edga/%' OR LOWER(user_agent) LIKE '%edge%' THEN 'Edge'
        WHEN LOWER(user_agent) LIKE '%opr/%' OR LOWER(user_agent) LIKE '%opera%' THEN 'Opera'
        WHEN LOWER(user_agent) LIKE '%firefox/%' OR LOWER(user_agent) LIKE '%fxios/%' THEN 'Firefox'
        WHEN LOWER(user_agent) LIKE '%chrome/%' OR LOWER(user_agent) LIKE '%crios/%' THEN 'Chrome'
        WHEN LOWER(user_agent) LIKE '%safari/%' THEN 'Safari'
        ELSE 'Other'
    END,
    os_family = CASE
        WHEN user_agent IS NULL OR TRIM(user_agent) = '' THEN 'Unknown'
        WHEN LOWER(user_agent) LIKE '%windows%' THEN 'Windows'
        WHEN LOWER(user_agent) LIKE '%iphone%' OR LOWER(user_agent) LIKE '%ipad%' OR LOWER(user_agent) LIKE '%ipod%' THEN 'iOS'
        WHEN LOWER(user_agent) LIKE '%mac os x%' OR LOWER(user_agent) LIKE '%macintosh%' THEN 'Mac OS X'
        WHEN LOWER(user_agent) LIKE '%android%' THEN 'Android'
        WHEN LOWER(user_agent) LIKE '%linux%' THEN 'Linux'
        ELSE 'Other'
    END
WHERE browser_family IS NULL;
