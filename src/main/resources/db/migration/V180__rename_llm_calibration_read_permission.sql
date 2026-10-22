-- Rename the person permission; the llm.calibration.read service scope is not changed.
DROP TEMPORARY TABLE IF EXISTS users_llm_calibration_permission_users;
CREATE TEMPORARY TABLE users_llm_calibration_permission_users (
    user_id CHAR(36) NOT NULL PRIMARY KEY
) ENGINE=InnoDB;

INSERT IGNORE INTO users_llm_calibration_permission_users (user_id)
SELECT assignment.user_id
FROM user_pack_assignments AS assignment
JOIN permission_pack_items AS item ON item.pack_id = assignment.pack_id
WHERE item.permission_code = 'llm.calibration.read';

INSERT IGNORE INTO users_llm_calibration_permission_users (user_id)
SELECT user_id
FROM user_permission_grants
WHERE permission_code = 'llm.calibration.read';

INSERT INTO account_access_versions (user_id, version, updated_at)
SELECT user_id, 1, CURRENT_TIMESTAMP(6)
FROM users_llm_calibration_permission_users
ON DUPLICATE KEY UPDATE
    version = account_access_versions.version + 1,
    updated_at = VALUES(updated_at);

-- Preserve custom-pack entries even if the destination code already exists.
INSERT IGNORE INTO permission_pack_items (pack_id, permission_code)
SELECT pack_id, 'llm.calibrations.read'
FROM permission_pack_items
WHERE permission_code = 'llm.calibration.read';

DELETE FROM permission_pack_items
WHERE permission_code = 'llm.calibration.read';

-- Preserve the stricter DENY if both codes are already granted to an account.
INSERT INTO user_permission_grants (user_id, permission_code, effect, created_by_user_id, created_at)
SELECT source_grant.user_id, 'llm.calibrations.read', source_grant.effect,
       source_grant.created_by_user_id, source_grant.created_at
FROM user_permission_grants AS source_grant
WHERE source_grant.permission_code = 'llm.calibration.read'
ON DUPLICATE KEY UPDATE
    created_by_user_id = CASE
        WHEN user_permission_grants.effect = 'DENY' THEN user_permission_grants.created_by_user_id
        WHEN VALUES(effect) = 'DENY' OR VALUES(created_at) > user_permission_grants.created_at
            THEN VALUES(created_by_user_id)
        ELSE user_permission_grants.created_by_user_id
    END,
    created_at = CASE
        WHEN user_permission_grants.effect = 'DENY' THEN user_permission_grants.created_at
        WHEN VALUES(effect) = 'DENY' OR VALUES(created_at) > user_permission_grants.created_at
            THEN VALUES(created_at)
        ELSE user_permission_grants.created_at
    END,
    effect = CASE
        WHEN user_permission_grants.effect = 'DENY' OR VALUES(effect) = 'DENY' THEN 'DENY'
        ELSE 'ALLOW'
    END;

DELETE FROM user_permission_grants
WHERE permission_code = 'llm.calibration.read';

DROP TEMPORARY TABLE users_llm_calibration_permission_users;
