-- Align the existing platform factory pack with the scoped Compose catalogue.
-- Advance each assigned account once, and only when this pack gains permissions.
INSERT INTO account_access_versions (user_id, version, updated_at)
SELECT DISTINCT assignment.user_id, 1, UTC_TIMESTAMP(6)
FROM permission_packs AS pack
JOIN user_pack_assignments AS assignment ON assignment.pack_id = pack.id
WHERE pack.pack_key = 'PLATFORM_SUPER_ADMIN'
  AND pack.organization_id IS NULL
  AND pack.kind = 'SYSTEM'
  AND pack.holder_kind = 'PLATFORM'
  AND pack.deleted_at IS NULL
  AND (
      NOT EXISTS (SELECT 1 FROM permission_pack_items WHERE pack_id = pack.id
                  AND permission_code = 'notifications.categories.write')
      OR NOT EXISTS (SELECT 1 FROM permission_pack_items WHERE pack_id = pack.id
                     AND permission_code = 'notifications.templates.write')
      OR NOT EXISTS (SELECT 1 FROM permission_pack_items WHERE pack_id = pack.id
                     AND permission_code = 'notifications.triggers.write')
      OR NOT EXISTS (SELECT 1 FROM permission_pack_items WHERE pack_id = pack.id
                     AND permission_code = 'sandbox.grading-profile.write')
  )
ON DUPLICATE KEY UPDATE
    version = account_access_versions.version + 1,
    updated_at = UTC_TIMESTAMP(6);

INSERT IGNORE INTO permission_pack_items (pack_id, permission_code)
SELECT pack.id, permissions_to_add.permission_code
FROM permission_packs AS pack
CROSS JOIN (
    SELECT 'notifications.categories.write' AS permission_code
    UNION ALL SELECT 'notifications.templates.write'
    UNION ALL SELECT 'notifications.triggers.write'
    UNION ALL SELECT 'sandbox.grading-profile.write'
) AS permissions_to_add
WHERE pack.pack_key = 'PLATFORM_SUPER_ADMIN'
  AND pack.organization_id IS NULL
  AND pack.kind = 'SYSTEM'
  AND pack.holder_kind = 'PLATFORM'
  AND pack.deleted_at IS NULL;
