-- Move the Git integration write from the platform pack to the organization administrators,
-- rename the Backoffice M2M scope in place, and record the added pairs as first seen.
-- Only system pack contents and the service-client scope change; organization overrides,
-- custom packs, direct grants and client secrets are preserved.
-- The seeder is additive and cannot remove a pair already seen, so the platform removal lives here.
DROP TEMPORARY TABLE IF EXISTS users_organization_git_pack_permissions_to_add;
CREATE TEMPORARY TABLE users_organization_git_pack_permissions_to_add (
    pack_key VARCHAR(60) NOT NULL,
    holder_kind VARCHAR(12) NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    PRIMARY KEY (pack_key, permission_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

DROP TEMPORARY TABLE IF EXISTS users_organization_git_pack_permissions_to_remove;
CREATE TEMPORARY TABLE users_organization_git_pack_permissions_to_remove (
    pack_key VARCHAR(60) NOT NULL,
    holder_kind VARCHAR(12) NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    PRIMARY KEY (pack_key, permission_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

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

-- The temporary tables only hold the input sets: they are session-local, are recreated on retry
-- and are not part of the rollback. Every real-table change is one transaction, so a failure
-- leaves either the whole permission move, the first-seen rows and the scope rename, or none.
START TRANSACTION;

-- Bump before changing items inside the same transaction: a holder never sees a stale cached
-- permission after the commit.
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

-- The seeder only adds pairs it has not seen. Recording the new pairs here makes an
-- administrator's later removal take effect immediately instead of being re-added once.
INSERT IGNORE INTO permission_catalog_seen_codes (pack_key, permission_code, first_seen_at)
SELECT pack_key, permission_code, UTC_TIMESTAMP(6)
FROM users_organization_git_pack_permissions_to_add;

-- Rename the Backoffice M2M scope in the same transaction as the permission move, so the
-- new catalogue and a usable client scope land together. It preserves the client id, the
-- secret and every unrelated scope, and running it twice changes nothing.
INSERT IGNORE INTO service_client_scopes (service_client_id, scope)
SELECT service_client_id, 'backoffice.git.organization-repository.read'
FROM service_client_scopes
WHERE scope = 'backoffice.git.global-repository.read';

DELETE FROM service_client_scopes
WHERE scope = 'backoffice.git.global-repository.read';

COMMIT;

DROP TEMPORARY TABLE users_organization_git_affected_users;
DROP TEMPORARY TABLE users_organization_git_pack_permissions_to_add;
DROP TEMPORARY TABLE users_organization_git_pack_permissions_to_remove;
