-- Permission codes for the endpoints develop added with role-only guards in Market, Practical and Theoretical.
-- Each code goes to the system packs of the roles that endpoint already required (no access is widened or narrowed).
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
    ('STUDENT', 'ORGANIZATION', 'market.auction.bid'),
    ('STUDENT', 'ORGANIZATION', 'theoretical-challenge.telemetry.write'),
    ('PROFESSOR', 'ORGANIZATION', 'market.auction-management.read'),
    ('PROFESSOR', 'ORGANIZATION', 'market.chest.read'),
    ('PROFESSOR', 'ORGANIZATION', 'market.chest.write'),
    ('PROFESSOR', 'ORGANIZATION', 'practical-challenge.authoring-copilot.read'),
    ('PROFESSOR', 'ORGANIZATION', 'practical-challenge.authoring-copilot.write'),
    ('PROFESSOR', 'ORGANIZATION', 'practical-challenge.bugfix-baseline.read'),
    ('PROFESSOR', 'ORGANIZATION', 'practical-challenge.bugfix-baseline.write'),
    ('PROFESSOR', 'ORGANIZATION', 'practical-challenge.code-review.read'),
    ('PROFESSOR', 'ORGANIZATION', 'practical-challenge.code-review.write'),
    ('PROFESSOR', 'ORGANIZATION', 'practical-challenge.correction.requeue'),
    ('PROFESSOR', 'ORGANIZATION', 'practical-challenge.git-authorization.read'),
    ('PROFESSOR', 'ORGANIZATION', 'practical-challenge.git-authorization.write'),
    ('PROFESSOR', 'ORGANIZATION', 'practical-challenge.grade-adjustment.read'),
    ('PROFESSOR', 'ORGANIZATION', 'practical-challenge.grade-adjustment.write'),
    ('PROFESSOR', 'ORGANIZATION', 'practical-challenge.regrade.read'),
    ('PROFESSOR', 'ORGANIZATION', 'practical-challenge.regrade.write'),
    ('PROFESSOR', 'ORGANIZATION', 'theoretical-challenge.integrity.read'),
    ('PROFESSOR', 'ORGANIZATION', 'theoretical-challenge.integrity.write'),
    ('PROFESSOR', 'ORGANIZATION', 'theoretical-challenge.item.export'),
    ('GESTOR', 'ORGANIZATION', 'market.auction-management.read'),
    ('GESTOR', 'ORGANIZATION', 'market.chest.read'),
    ('GESTOR', 'ORGANIZATION', 'market.chest.write'),
    ('ADMIN', 'ORGANIZATION', 'market.auction-management.read'),
    ('ADMIN', 'ORGANIZATION', 'market.chest.read'),
    ('ADMIN', 'ORGANIZATION', 'market.chest.write'),
    ('ADMIN', 'ORGANIZATION', 'theoretical-challenge.integrity.read'),
    ('ADMIN', 'ORGANIZATION', 'theoretical-challenge.integrity.write'),
    ('ADMIN', 'ORGANIZATION', 'theoretical-challenge.item.export'),
    ('ORG_ADMIN', 'ORGANIZATION', 'market.auction-management.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'market.chest.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'market.chest.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'theoretical-challenge.integrity.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'theoretical-challenge.integrity.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'theoretical-challenge.item.export');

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
