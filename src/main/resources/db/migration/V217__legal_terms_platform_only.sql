-- Terms and conditions are platform-wide (no organization column anywhere), so the permissions that
-- manage them leave every organization pack and belong to the platform super administrator only.
-- Every organization pack (the system administrator packs and custom ones) loses both codes; the system
-- PLATFORM_SUPER_ADMIN pack gains them if missing. Direct per-account grants are left untouched.
-- Idempotent: a second run finds nothing to delete and nothing to insert.
-- The two codes are an inline derived table: MySQL cannot reopen a TEMPORARY table twice in one
-- query, and the first statement below reads them on both sides of a UNION.
DROP TEMPORARY TABLE IF EXISTS users_legal_terms_affected_users;
CREATE TEMPORARY TABLE users_legal_terms_affected_users (
    user_id CHAR(36) NOT NULL PRIMARY KEY
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Holders of an organization pack that carries a code, and holders of the platform pack missing one.
INSERT IGNORE INTO users_legal_terms_affected_users (user_id)
SELECT assignment.user_id
FROM permission_packs AS pack
JOIN permission_pack_items AS item ON item.pack_id = pack.id
JOIN (SELECT 'users.legal-terms.read' AS permission_code UNION ALL SELECT 'users.legal-terms.write') AS code ON code.permission_code = item.permission_code
JOIN user_pack_assignments AS assignment ON assignment.pack_id = pack.id
WHERE pack.holder_kind = 'ORGANIZATION'
UNION
SELECT assignment.user_id
FROM permission_packs AS pack
JOIN user_pack_assignments AS assignment ON assignment.pack_id = pack.id
JOIN (SELECT 'users.legal-terms.read' AS permission_code UNION ALL SELECT 'users.legal-terms.write') AS code
LEFT JOIN permission_pack_items AS item
    ON item.pack_id = pack.id AND item.permission_code = code.permission_code
WHERE pack.pack_key = 'PLATFORM_SUPER_ADMIN' AND pack.holder_kind = 'PLATFORM'
  AND pack.organization_id IS NULL AND pack.kind = 'SYSTEM' AND pack.deleted_at IS NULL
  AND item.pack_id IS NULL;

START TRANSACTION;

-- Bump before changing items inside the same transaction: a holder never sees a stale cached
-- permission after the commit.
INSERT INTO account_access_versions (user_id, version, updated_at)
SELECT user_id, 1, UTC_TIMESTAMP(6)
FROM users_legal_terms_affected_users
ON DUPLICATE KEY UPDATE
    version = account_access_versions.version + 1,
    updated_at = UTC_TIMESTAMP(6);

INSERT IGNORE INTO permission_pack_items (pack_id, permission_code)
SELECT pack.id, code.permission_code
FROM permission_packs AS pack
JOIN (SELECT 'users.legal-terms.read' AS permission_code UNION ALL SELECT 'users.legal-terms.write') AS code
WHERE pack.pack_key = 'PLATFORM_SUPER_ADMIN' AND pack.holder_kind = 'PLATFORM'
  AND pack.organization_id IS NULL AND pack.kind = 'SYSTEM' AND pack.deleted_at IS NULL;

DELETE item
FROM permission_pack_items AS item
JOIN permission_packs AS pack ON pack.id = item.pack_id
JOIN (SELECT 'users.legal-terms.read' AS permission_code UNION ALL SELECT 'users.legal-terms.write') AS code ON code.permission_code = item.permission_code
WHERE pack.holder_kind = 'ORGANIZATION';

-- The seeder only adds pairs it has not seen. Recording the platform pairs keeps a later removal
-- by a platform administrator from being undone at the next startup. Only for a pack the seeder
-- already reconciled: a pack with no seen pairs still owes its one-time factory alignment, and
-- seen rows written here would make the seeder extend it instead and never prune its stray codes.
INSERT IGNORE INTO permission_catalog_seen_codes (pack_key, permission_code, first_seen_at)
SELECT 'PLATFORM_SUPER_ADMIN', permission_code, UTC_TIMESTAMP(6)
FROM (SELECT 'users.legal-terms.read' AS permission_code UNION ALL SELECT 'users.legal-terms.write') AS code
WHERE EXISTS (SELECT 1 FROM permission_catalog_seen_codes AS known WHERE known.pack_key = 'PLATFORM_SUPER_ADMIN');

COMMIT;

DROP TEMPORARY TABLE users_legal_terms_affected_users;
