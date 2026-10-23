-- Splits the staff directory from account administration: users.directory.read serves GET /users (staff rows)
-- and public profiles; users.users.read stays for managing accounts. PROFESSOR swaps the second for the first.
-- Idempotent: INSERT IGNORE and DELETE by code. Organization pack overrides, custom packs and grants are explicit
-- customizations and are left as they are (the retired-from-PROFESSOR code still exists in the catalogue).
DROP TEMPORARY TABLE IF EXISTS users_directory_pack_permissions_to_add;
CREATE TEMPORARY TABLE users_directory_pack_permissions_to_add (
    pack_key VARCHAR(60) NOT NULL,
    holder_kind VARCHAR(20) NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    PRIMARY KEY (pack_key, permission_code)
) ENGINE=InnoDB;

INSERT INTO users_directory_pack_permissions_to_add (pack_key, holder_kind, permission_code)
VALUES
    ('PROFESSOR', 'ORGANIZATION', 'users.directory.read'),
    ('GESTOR', 'ORGANIZATION', 'users.directory.read'),
    ('ADMIN', 'ORGANIZATION', 'users.directory.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'users.directory.read');

-- Advance each affected account once, before the packs change.
DROP TEMPORARY TABLE IF EXISTS users_directory_affected_users;
CREATE TEMPORARY TABLE users_directory_affected_users (
    user_id CHAR(36) NOT NULL PRIMARY KEY
) ENGINE=InnoDB;

INSERT IGNORE INTO users_directory_affected_users (user_id)
SELECT assignment.user_id
FROM permission_packs AS pack
JOIN user_pack_assignments AS assignment ON assignment.pack_id = pack.id
JOIN users_directory_pack_permissions_to_add AS expected
    ON expected.pack_key = pack.pack_key AND expected.holder_kind = pack.holder_kind
LEFT JOIN permission_pack_items AS item
    ON item.pack_id = pack.id AND item.permission_code = expected.permission_code
WHERE pack.organization_id IS NULL
  AND pack.kind = 'SYSTEM'
  AND pack.deleted_at IS NULL
  AND item.pack_id IS NULL;

INSERT IGNORE INTO users_directory_affected_users (user_id)
SELECT assignment.user_id
FROM permission_packs AS pack
JOIN user_pack_assignments AS assignment ON assignment.pack_id = pack.id
JOIN permission_pack_items AS item ON item.pack_id = pack.id AND item.permission_code = 'users.users.read'
WHERE pack.organization_id IS NULL
  AND pack.kind = 'SYSTEM'
  AND pack.deleted_at IS NULL
  AND pack.pack_key = 'PROFESSOR'
  AND pack.holder_kind = 'ORGANIZATION';

INSERT INTO account_access_versions (user_id, version, updated_at)
SELECT user_id, 1, UTC_TIMESTAMP(6)
FROM users_directory_affected_users
ON DUPLICATE KEY UPDATE
    version = account_access_versions.version + 1,
    updated_at = UTC_TIMESTAMP(6);

INSERT IGNORE INTO permission_pack_items (pack_id, permission_code)
SELECT pack.id, expected.permission_code
FROM permission_packs AS pack
JOIN users_directory_pack_permissions_to_add AS expected
    ON expected.pack_key = pack.pack_key AND expected.holder_kind = pack.holder_kind
WHERE pack.organization_id IS NULL
  AND pack.kind = 'SYSTEM'
  AND pack.deleted_at IS NULL;

DELETE item FROM permission_pack_items AS item
JOIN permission_packs AS pack ON pack.id = item.pack_id
WHERE item.permission_code = 'users.users.read'
  AND pack.organization_id IS NULL
  AND pack.kind = 'SYSTEM'
  AND pack.deleted_at IS NULL
  AND pack.pack_key = 'PROFESSOR'
  AND pack.holder_kind = 'ORGANIZATION';

DROP TEMPORARY TABLE users_directory_affected_users;
DROP TEMPORARY TABLE users_directory_pack_permissions_to_add;
