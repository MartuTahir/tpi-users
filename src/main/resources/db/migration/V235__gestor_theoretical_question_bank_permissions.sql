-- GESTOR gets the theoretical question bank permissions: item.read, item.write, item.export, marketplace.read and
-- marketplace.write. Theoretical-challenge already admits an assigned GESTOR to the course bank, but the GESTOR pack
-- held none of these codes, so a manager's effective snapshot lacked theoretical-challenge.item.read and the front
-- kept the bank closed. Course membership and the read/write capability of each course stay enforced by Courses and
-- by theoretical-challenge on every request: the grant opens no course by itself.
-- A pair the startup reconciliation or a platform administrator has already considered
-- (permission_catalog_seen_codes) is never granted again: BasePackAdministration.remove records the pair, so an
-- explicit removal from the global GESTOR pack stays removed. The same eligible set (missing and unseen) drives the
-- access-version bump and the insert, so no account is invalidated for a code it will not receive.
-- Idempotent: the INSERT is IGNORE and nothing is deleted. Organization pack overrides, custom packs and grants keep
-- their own sets, so an explicit denial is never overridden.
DROP TEMPORARY TABLE IF EXISTS users_batch_pack_permissions_to_add;
CREATE TEMPORARY TABLE users_batch_pack_permissions_to_add (
    pack_key VARCHAR(60) NOT NULL,
    holder_kind VARCHAR(20) NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    PRIMARY KEY (pack_key, permission_code)
) ENGINE=InnoDB;

INSERT INTO users_batch_pack_permissions_to_add (pack_key, holder_kind, permission_code)
VALUES
    ('GESTOR', 'ORGANIZATION', 'theoretical-challenge.item.export'),
    ('GESTOR', 'ORGANIZATION', 'theoretical-challenge.item.read'),
    ('GESTOR', 'ORGANIZATION', 'theoretical-challenge.item.write'),
    ('GESTOR', 'ORGANIZATION', 'theoretical-challenge.marketplace.read'),
    ('GESTOR', 'ORGANIZATION', 'theoretical-challenge.marketplace.write');

DROP TEMPORARY TABLE IF EXISTS users_batch_eligible_pack_items;
CREATE TEMPORARY TABLE users_batch_eligible_pack_items (
    pack_id CHAR(36) NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    PRIMARY KEY (pack_id, permission_code)
) ENGINE=InnoDB;

INSERT INTO users_batch_eligible_pack_items (pack_id, permission_code)
SELECT pack.id, expected.permission_code
FROM permission_packs AS pack
JOIN users_batch_pack_permissions_to_add AS expected
    ON expected.pack_key = pack.pack_key AND expected.holder_kind = pack.holder_kind
LEFT JOIN permission_pack_items AS item
    ON item.pack_id = pack.id AND item.permission_code = expected.permission_code
LEFT JOIN permission_catalog_seen_codes AS seen
    ON seen.pack_key = pack.pack_key AND seen.permission_code = expected.permission_code
WHERE pack.organization_id IS NULL
  AND pack.kind = 'SYSTEM'
  AND pack.deleted_at IS NULL
  AND item.pack_id IS NULL
  AND seen.pack_key IS NULL;

DROP TEMPORARY TABLE IF EXISTS users_batch_affected_users;
CREATE TEMPORARY TABLE users_batch_affected_users (
    user_id CHAR(36) NOT NULL PRIMARY KEY
) ENGINE=InnoDB;

INSERT IGNORE INTO users_batch_affected_users (user_id)
SELECT DISTINCT assignment.user_id
FROM users_batch_eligible_pack_items AS eligible
JOIN user_pack_assignments AS assignment ON assignment.pack_id = eligible.pack_id;

INSERT INTO account_access_versions (user_id, version, updated_at)
SELECT user_id, 1, UTC_TIMESTAMP(6)
FROM users_batch_affected_users
ON DUPLICATE KEY UPDATE
    version = account_access_versions.version + 1,
    updated_at = UTC_TIMESTAMP(6);

INSERT IGNORE INTO permission_pack_items (pack_id, permission_code)
SELECT pack_id, permission_code
FROM users_batch_eligible_pack_items;

DROP TEMPORARY TABLE users_batch_affected_users;
DROP TEMPORARY TABLE users_batch_eligible_pack_items;
DROP TEMPORARY TABLE users_batch_pack_permissions_to_add;
