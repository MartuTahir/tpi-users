-- Add the Course attendance and Sandbox permissions from the package matrix.
-- Advance each assigned account once when a factory pack gains at least one permission.
DROP TEMPORARY TABLE IF EXISTS users_pack_permissions_to_add;
CREATE TEMPORARY TABLE users_pack_permissions_to_add (
    pack_key VARCHAR(60) NOT NULL,
    holder_kind VARCHAR(20) NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    PRIMARY KEY (pack_key, permission_code)
) ENGINE=InnoDB;

INSERT INTO users_pack_permissions_to_add (pack_key, holder_kind, permission_code)
VALUES
    ('STUDENT', 'ORGANIZATION', 'course.attendance.self'),
    ('PROFESSOR', 'ORGANIZATION', 'course.attendance.read'),
    ('PROFESSOR', 'ORGANIZATION', 'course.attendance.write'),
    ('PROFESSOR', 'ORGANIZATION', 'sandbox.target-assignment.read'),
    ('PROFESSOR', 'ORGANIZATION', 'sandbox.target-assignment.write'),
    ('GESTOR', 'ORGANIZATION', 'course.attendance.read'),
    ('GESTOR', 'ORGANIZATION', 'course.attendance.write'),
    ('ADMIN', 'ORGANIZATION', 'sandbox.target-assignment.read'),
    ('ADMIN', 'ORGANIZATION', 'sandbox.target-assignment.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'sandbox.target-assignment.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'sandbox.target-assignment.write'),
    ('PLATFORM_SUPER_ADMIN', 'PLATFORM', 'sandbox.pipeline-target.read'),
    ('PLATFORM_SUPER_ADMIN', 'PLATFORM', 'sandbox.pipeline-target.write');

INSERT INTO account_access_versions (user_id, version, updated_at)
SELECT DISTINCT assignment.user_id, 1, UTC_TIMESTAMP(6)
FROM permission_packs AS pack
JOIN user_pack_assignments AS assignment ON assignment.pack_id = pack.id
JOIN users_pack_permissions_to_add AS expected
    ON expected.pack_key = pack.pack_key AND expected.holder_kind = pack.holder_kind
LEFT JOIN permission_pack_items AS item
    ON item.pack_id = pack.id AND item.permission_code = expected.permission_code
WHERE pack.organization_id IS NULL
  AND pack.kind = 'SYSTEM'
  AND pack.deleted_at IS NULL
  AND item.pack_id IS NULL
ON DUPLICATE KEY UPDATE
    version = account_access_versions.version + 1,
    updated_at = UTC_TIMESTAMP(6);

INSERT IGNORE INTO permission_pack_items (pack_id, permission_code)
SELECT pack.id, expected.permission_code
FROM permission_packs AS pack
JOIN users_pack_permissions_to_add AS expected
    ON expected.pack_key = pack.pack_key AND expected.holder_kind = pack.holder_kind
LEFT JOIN permission_pack_items AS item
    ON item.pack_id = pack.id AND item.permission_code = expected.permission_code
WHERE pack.organization_id IS NULL
  AND pack.kind = 'SYSTEM'
  AND pack.deleted_at IS NULL
  AND item.pack_id IS NULL;

DROP TEMPORARY TABLE users_pack_permissions_to_add;
