-- Grant organization-scoped Backoffice configuration writes to the administrator packs.
-- Advance assigned accounts only when a factory pack gains one or more permissions.
INSERT INTO account_access_versions (user_id, version, updated_at)
SELECT DISTINCT assignment.user_id, 1, UTC_TIMESTAMP(6)
FROM permission_packs AS pack
JOIN user_pack_assignments AS assignment ON assignment.pack_id = pack.id
WHERE pack.pack_key IN ('ADMIN', 'ORG_ADMIN')
  AND pack.organization_id IS NULL
  AND pack.kind = 'SYSTEM'
  AND pack.holder_kind = 'ORGANIZATION'
  AND pack.deleted_at IS NULL
  AND (
      NOT EXISTS (SELECT 1 FROM permission_pack_items WHERE pack_id = pack.id
                  AND permission_code = 'backoffice.parameters.write')
      OR NOT EXISTS (SELECT 1 FROM permission_pack_items WHERE pack_id = pack.id
                     AND permission_code = 'backoffice.settings.write')
      OR NOT EXISTS (SELECT 1 FROM permission_pack_items WHERE pack_id = pack.id
                     AND permission_code = 'backoffice.llm.write')
  )
ON DUPLICATE KEY UPDATE
    version = account_access_versions.version + 1,
    updated_at = UTC_TIMESTAMP(6);

INSERT IGNORE INTO permission_pack_items (pack_id, permission_code)
SELECT pack.id, permissions_to_add.permission_code
FROM permission_packs AS pack
CROSS JOIN (
    SELECT 'backoffice.parameters.write' AS permission_code
    UNION ALL SELECT 'backoffice.settings.write'
    UNION ALL SELECT 'backoffice.llm.write'
) AS permissions_to_add
WHERE pack.pack_key IN ('ADMIN', 'ORG_ADMIN')
  AND pack.organization_id IS NULL
  AND pack.kind = 'SYSTEM'
  AND pack.holder_kind = 'ORGANIZATION'
  AND pack.deleted_at IS NULL;
