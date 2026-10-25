-- Develop added aggregate dashboard endpoints guarded only by roles: Users' admin stats (ADMIN, GESTOR), Accounting's
-- organization economy summary (ADMIN) and cohort economy summary/timeline (ADMIN, PROFESSOR, GESTOR). They are now
-- gated by permission codes, granted to the system packs of exactly those roles (ORG_ADMIN shares ADMIN's set) and
-- never to STUDENT. platform.user-stats.read lets the platform super admin read platform-wide user totals.
-- Idempotent: the INSERT is IGNORE and nothing is deleted. Organization pack overrides, custom packs and grants keep
-- their own sets.
DROP TEMPORARY TABLE IF EXISTS users_batch_pack_permissions_to_add;
CREATE TEMPORARY TABLE users_batch_pack_permissions_to_add (
    pack_key VARCHAR(60) NOT NULL,
    holder_kind VARCHAR(20) NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    PRIMARY KEY (pack_key, permission_code)
) ENGINE=InnoDB;

INSERT INTO users_batch_pack_permissions_to_add (pack_key, holder_kind, permission_code)
VALUES
    ('PROFESSOR', 'ORGANIZATION', 'accounting.cohort-economy.read'),
    ('GESTOR', 'ORGANIZATION', 'accounting.cohort-economy.read'),
    ('GESTOR', 'ORGANIZATION', 'users.stats.read'),
    ('ADMIN', 'ORGANIZATION', 'accounting.cohort-economy.read'),
    ('ADMIN', 'ORGANIZATION', 'accounting.economy.read'),
    ('ADMIN', 'ORGANIZATION', 'users.stats.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'accounting.cohort-economy.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'accounting.economy.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'users.stats.read'),
    ('PLATFORM_SUPER_ADMIN', 'PLATFORM', 'platform.user-stats.read');

DROP TEMPORARY TABLE IF EXISTS users_batch_affected_users;
CREATE TEMPORARY TABLE users_batch_affected_users (
    user_id CHAR(36) NOT NULL PRIMARY KEY
) ENGINE=InnoDB;

INSERT IGNORE INTO users_batch_affected_users (user_id)
SELECT assignment.user_id
FROM permission_packs AS pack
JOIN user_pack_assignments AS assignment ON assignment.pack_id = pack.id
JOIN users_batch_pack_permissions_to_add AS expected
    ON expected.pack_key = pack.pack_key AND expected.holder_kind = pack.holder_kind
LEFT JOIN permission_pack_items AS item
    ON item.pack_id = pack.id AND item.permission_code = expected.permission_code
WHERE pack.organization_id IS NULL
  AND pack.kind = 'SYSTEM'
  AND pack.deleted_at IS NULL
  AND item.pack_id IS NULL;

INSERT INTO account_access_versions (user_id, version, updated_at)
SELECT user_id, 1, UTC_TIMESTAMP(6)
FROM users_batch_affected_users
ON DUPLICATE KEY UPDATE
    version = account_access_versions.version + 1,
    updated_at = UTC_TIMESTAMP(6);

INSERT IGNORE INTO permission_pack_items (pack_id, permission_code)
SELECT pack.id, expected.permission_code
FROM permission_packs AS pack
JOIN users_batch_pack_permissions_to_add AS expected
    ON expected.pack_key = pack.pack_key AND expected.holder_kind = pack.holder_kind
WHERE pack.organization_id IS NULL
  AND pack.kind = 'SYSTEM'
  AND pack.deleted_at IS NULL;

DROP TEMPORARY TABLE users_batch_affected_users;
DROP TEMPORARY TABLE users_batch_pack_permissions_to_add;
