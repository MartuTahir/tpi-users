-- Practical's refactoring baseline controller (develop) was guarded only by the PROFESSOR role. Its twin, the bug-fix
-- baseline, is gated by practical-challenge.bugfix-baseline.read/write, which V190 gave to the PROFESSOR pack.
-- Adds the matching practical-challenge.refactoring-baseline.read/write codes to the PROFESSOR system pack only, so no
-- access is widened or narrowed. Idempotent: the INSERT is IGNORE and nothing is deleted. Organization pack
-- overrides, custom packs and grants keep their own sets.
DROP TEMPORARY TABLE IF EXISTS users_batch_pack_permissions_to_add;
CREATE TEMPORARY TABLE users_batch_pack_permissions_to_add (
    pack_key VARCHAR(60) NOT NULL,
    holder_kind VARCHAR(20) NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    PRIMARY KEY (pack_key, permission_code)
) ENGINE=InnoDB;

INSERT INTO users_batch_pack_permissions_to_add (pack_key, holder_kind, permission_code)
VALUES
    ('PROFESSOR', 'ORGANIZATION', 'practical-challenge.refactoring-baseline.read'),
    ('PROFESSOR', 'ORGANIZATION', 'practical-challenge.refactoring-baseline.write');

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
