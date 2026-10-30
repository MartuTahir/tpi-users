DROP TEMPORARY TABLE IF EXISTS users_global_git_setting_affected;
CREATE TEMPORARY TABLE users_global_git_setting_affected (
    user_id CHAR(36) NOT NULL PRIMARY KEY
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT IGNORE INTO users_global_git_setting_affected (user_id)
SELECT assignment.user_id
FROM permission_packs AS pack
JOIN user_pack_assignments AS assignment ON assignment.pack_id = pack.id
JOIN permission_pack_items AS item ON item.pack_id = pack.id
WHERE pack.pack_key = 'PLATFORM_SUPER_ADMIN'
  AND pack.holder_kind = 'PLATFORM'
  AND pack.organization_id IS NULL
  AND pack.kind = 'SYSTEM'
  AND pack.deleted_at IS NULL
  AND item.permission_code = 'users.platform-settings.write';

START TRANSACTION;

INSERT INTO account_access_versions (user_id, version, updated_at)
SELECT user_id, 1, UTC_TIMESTAMP(6)
FROM users_global_git_setting_affected
ON DUPLICATE KEY UPDATE
    version = account_access_versions.version + 1,
    updated_at = UTC_TIMESTAMP(6);

DELETE item
FROM permission_pack_items AS item
JOIN permission_packs AS pack ON pack.id = item.pack_id
WHERE pack.pack_key = 'PLATFORM_SUPER_ADMIN'
  AND pack.holder_kind = 'PLATFORM'
  AND pack.organization_id IS NULL
  AND pack.kind = 'SYSTEM'
  AND pack.deleted_at IS NULL
  AND item.permission_code = 'users.platform-settings.write';

COMMIT;

DROP TEMPORARY TABLE users_global_git_setting_affected;
