-- Move the Git integration write from the platform pack to the organization administrators.
-- This only changes system pack contents; organization overrides, custom packs, and direct grants are preserved.
-- The seeder is additive and cannot remove a pair already seen, so the platform removal lives here.
DROP TEMPORARY TABLE IF EXISTS users_organization_git_pack_permissions_to_add;
CREATE TEMPORARY TABLE users_organization_git_pack_permissions_to_add (
    pack_key VARCHAR(60) NOT NULL,
    holder_kind VARCHAR(20) NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    PRIMARY KEY (pack_key, permission_code)
) ENGINE=InnoDB;

DROP TEMPORARY TABLE IF EXISTS users_organization_git_pack_permissions_to_remove;
CREATE TEMPORARY TABLE users_organization_git_pack_permissions_to_remove (
    pack_key VARCHAR(60) NOT NULL,
    holder_kind VARCHAR(20) NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    PRIMARY KEY (pack_key, permission_code)
) ENGINE=InnoDB;

INSERT INTO users_organization_git_pack_permissions_to_add (pack_key, holder_kind, permission_code)
VALUES
    ('ADMIN', 'ORGANIZATION', 'backoffice.git.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'backoffice.git.write');

INSERT INTO users_organization_git_pack_permissions_to_remove (pack_key, holder_kind, permission_code)
VALUES
    ('PLATFORM_SUPER_ADMIN', 'PLATFORM', 'backoffice.git.write');

DROP TEMPORARY TABLE IF EXISTS users_organization_git_affected_users;
CREATE TEMPORARY TABLE users_organization_git_affected_users (
    user_id CHAR(36) NOT NULL PRIMARY KEY
) ENGINE=InnoDB;

INSERT IGNORE INTO users_organization_git_affected_users (user_id)
SELECT assignment.user_id
FROM permission_packs AS pack
JOIN user_pack_assignments AS assignment ON assignment.pack_id = pack.id
JOIN users_organization_git_pack_permissions_to_add AS expected
    ON expected.pack_key = pack.pack_key AND expected.holder_kind = pack.holder_kind
LEFT JOIN permission_pack_items AS item
    ON item.pack_id = pack.id AND item.permission_code = expected.permission_code
WHERE pack.organization_id IS NULL AND pack.kind = 'SYSTEM' AND pack.deleted_at IS NULL AND item.pack_id IS NULL
UNION
SELECT assignment.user_id
FROM permission_packs AS pack
JOIN user_pack_assignments AS assignment ON assignment.pack_id = pack.id
JOIN users_organization_git_pack_permissions_to_remove AS expected
    ON expected.pack_key = pack.pack_key AND expected.holder_kind = pack.holder_kind
JOIN permission_pack_items AS item
    ON item.pack_id = pack.id AND item.permission_code = expected.permission_code
WHERE pack.organization_id IS NULL AND pack.kind = 'SYSTEM' AND pack.deleted_at IS NULL;

INSERT INTO account_access_versions (user_id, version, updated_at)
SELECT user_id, 1, UTC_TIMESTAMP(6)
FROM users_organization_git_affected_users
ON DUPLICATE KEY UPDATE
    version = account_access_versions.version + 1,
    updated_at = UTC_TIMESTAMP(6);

INSERT IGNORE INTO permission_pack_items (pack_id, permission_code)
SELECT pack.id, expected.permission_code
FROM permission_packs AS pack
JOIN users_organization_git_pack_permissions_to_add AS expected
    ON expected.pack_key = pack.pack_key AND expected.holder_kind = pack.holder_kind
WHERE pack.organization_id IS NULL AND pack.kind = 'SYSTEM' AND pack.deleted_at IS NULL;

DELETE item
FROM permission_pack_items AS item
JOIN permission_packs AS pack ON pack.id = item.pack_id
JOIN users_organization_git_pack_permissions_to_remove AS expected
    ON expected.pack_key = pack.pack_key
   AND expected.holder_kind = pack.holder_kind
   AND expected.permission_code = item.permission_code
WHERE pack.organization_id IS NULL AND pack.kind = 'SYSTEM' AND pack.deleted_at IS NULL;

DROP TEMPORARY TABLE users_organization_git_affected_users;
DROP TEMPORARY TABLE users_organization_git_pack_permissions_to_add;
DROP TEMPORARY TABLE users_organization_git_pack_permissions_to_remove;
