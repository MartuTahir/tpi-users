-- HU #4076: V102 on develop already adds the family columns and indexes and
-- backfills rows present at that version. Keep this version in the linear
-- stream without repeating its DDL; rows inserted after V102 can still need
-- the same idempotent backfill before the application starts.
--
-- Keep these CASE rules in sync with V102 and UserAgentNormalizer.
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
