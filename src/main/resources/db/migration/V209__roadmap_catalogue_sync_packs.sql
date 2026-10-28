-- Replace the earlier Roadmap permission codes with the codes Roadmap enforces (roadmap.* catalogue sync).
-- This only changes system pack contents; organization overrides, custom packs, and direct grants are preserved.
DROP TEMPORARY TABLE IF EXISTS users_roadmap_sync_pack_permissions_to_add;
CREATE TEMPORARY TABLE users_roadmap_sync_pack_permissions_to_add (
    pack_key VARCHAR(60) NOT NULL,
    holder_kind VARCHAR(20) NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    PRIMARY KEY (pack_key, permission_code)
) ENGINE=InnoDB;

DROP TEMPORARY TABLE IF EXISTS users_roadmap_sync_pack_permissions_to_remove;
CREATE TEMPORARY TABLE users_roadmap_sync_pack_permissions_to_remove (
    pack_key VARCHAR(60) NOT NULL,
    holder_kind VARCHAR(20) NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    PRIMARY KEY (pack_key, permission_code)
) ENGINE=InnoDB;

INSERT INTO users_roadmap_sync_pack_permissions_to_add (pack_key, holder_kind, permission_code)
VALUES
    ('STUDENT', 'ORGANIZATION', 'roadmap.avatar.read'),
    ('STUDENT', 'ORGANIZATION', 'roadmap.avatar.write'),
    ('STUDENT', 'ORGANIZATION', 'roadmap.course-roadmaps.read'),
    ('STUDENT', 'ORGANIZATION', 'roadmap.mentor.read'),
    ('STUDENT', 'ORGANIZATION', 'roadmap.student-progress.read'),
    ('STUDENT', 'ORGANIZATION', 'roadmap.student-progress.write'),
    ('PROFESSOR', 'ORGANIZATION', 'roadmap.badges.read'),
    ('PROFESSOR', 'ORGANIZATION', 'roadmap.badges.write'),
    ('PROFESSOR', 'ORGANIZATION', 'roadmap.challenge-pool.read'),
    ('PROFESSOR', 'ORGANIZATION', 'roadmap.course-roadmaps.read'),
    ('PROFESSOR', 'ORGANIZATION', 'roadmap.course-roadmaps.write'),
    ('PROFESSOR', 'ORGANIZATION', 'roadmap.graph-tools.read'),
    ('PROFESSOR', 'ORGANIZATION', 'roadmap.mentor.read'),
    ('PROFESSOR', 'ORGANIZATION', 'roadmap.mentor.write'),
    ('PROFESSOR', 'ORGANIZATION', 'roadmap.students-progress.read'),
    ('GESTOR', 'ORGANIZATION', 'roadmap.badges.read'),
    ('GESTOR', 'ORGANIZATION', 'roadmap.badges.write'),
    ('GESTOR', 'ORGANIZATION', 'roadmap.challenge-pool.read'),
    ('GESTOR', 'ORGANIZATION', 'roadmap.cohort.write'),
    ('GESTOR', 'ORGANIZATION', 'roadmap.course-roadmaps.read'),
    ('GESTOR', 'ORGANIZATION', 'roadmap.course-roadmaps.write'),
    ('GESTOR', 'ORGANIZATION', 'roadmap.graph-tools.read'),
    ('GESTOR', 'ORGANIZATION', 'roadmap.mentor.read'),
    ('GESTOR', 'ORGANIZATION', 'roadmap.mentor.write'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.badges.read'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.badges.write'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.challenge-pool.read'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.cohort.write'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.course-roadmaps.read'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.course-roadmaps.write'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.graph-tools.read'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.maintenance.write'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.mentor.read'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.mentor.write'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.student-progress.write'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.students-progress.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.badges.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.badges.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.challenge-pool.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.cohort.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.course-roadmaps.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.course-roadmaps.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.graph-tools.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.maintenance.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.mentor.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.mentor.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.student-progress.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.students-progress.read');

INSERT INTO users_roadmap_sync_pack_permissions_to_remove (pack_key, holder_kind, permission_code)
VALUES
    ('STUDENT', 'ORGANIZATION', 'roadmap.progress.self'),
    ('STUDENT', 'ORGANIZATION', 'roadmap.reading.write'),
    ('PROFESSOR', 'ORGANIZATION', 'roadmap.badge.read'),
    ('PROFESSOR', 'ORGANIZATION', 'roadmap.badge.write'),
    ('PROFESSOR', 'ORGANIZATION', 'roadmap.challenge.read'),
    ('PROFESSOR', 'ORGANIZATION', 'roadmap.editor.read'),
    ('PROFESSOR', 'ORGANIZATION', 'roadmap.progress.read'),
    ('GESTOR', 'ORGANIZATION', 'roadmap.badge.read'),
    ('GESTOR', 'ORGANIZATION', 'roadmap.badge.write'),
    ('GESTOR', 'ORGANIZATION', 'roadmap.challenge.read'),
    ('GESTOR', 'ORGANIZATION', 'roadmap.editor.read'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.badge.read'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.badge.write'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.challenge.read'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.editor.read'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.graph.rebuild'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.outbox.write'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.progress.read'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.reading.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.badge.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.badge.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.challenge.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.editor.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.graph.rebuild'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.outbox.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.progress.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.reading.write');

DROP TEMPORARY TABLE IF EXISTS users_roadmap_sync_affected_users;
CREATE TEMPORARY TABLE users_roadmap_sync_affected_users (
    user_id CHAR(36) NOT NULL PRIMARY KEY
) ENGINE=InnoDB;

INSERT IGNORE INTO users_roadmap_sync_affected_users (user_id)
SELECT assignment.user_id
FROM permission_packs AS pack
JOIN user_pack_assignments AS assignment ON assignment.pack_id = pack.id
JOIN users_roadmap_sync_pack_permissions_to_add AS expected
    ON expected.pack_key = pack.pack_key AND expected.holder_kind = pack.holder_kind
LEFT JOIN permission_pack_items AS item
    ON item.pack_id = pack.id AND item.permission_code = expected.permission_code
WHERE pack.organization_id IS NULL AND pack.kind = 'SYSTEM' AND pack.deleted_at IS NULL AND item.pack_id IS NULL
UNION
SELECT assignment.user_id
FROM permission_packs AS pack
JOIN user_pack_assignments AS assignment ON assignment.pack_id = pack.id
JOIN users_roadmap_sync_pack_permissions_to_remove AS expected
    ON expected.pack_key = pack.pack_key AND expected.holder_kind = pack.holder_kind
JOIN permission_pack_items AS item
    ON item.pack_id = pack.id AND item.permission_code = expected.permission_code
WHERE pack.organization_id IS NULL AND pack.kind = 'SYSTEM' AND pack.deleted_at IS NULL;

INSERT INTO account_access_versions (user_id, version, updated_at)
SELECT user_id, 1, UTC_TIMESTAMP(6)
FROM users_roadmap_sync_affected_users
ON DUPLICATE KEY UPDATE
    version = account_access_versions.version + 1,
    updated_at = UTC_TIMESTAMP(6);

INSERT IGNORE INTO permission_pack_items (pack_id, permission_code)
SELECT pack.id, expected.permission_code
FROM permission_packs AS pack
JOIN users_roadmap_sync_pack_permissions_to_add AS expected
    ON expected.pack_key = pack.pack_key AND expected.holder_kind = pack.holder_kind
WHERE pack.organization_id IS NULL AND pack.kind = 'SYSTEM' AND pack.deleted_at IS NULL;

DELETE item
FROM permission_pack_items AS item
JOIN permission_packs AS pack ON pack.id = item.pack_id
JOIN users_roadmap_sync_pack_permissions_to_remove AS expected
    ON expected.pack_key = pack.pack_key
   AND expected.holder_kind = pack.holder_kind
   AND expected.permission_code = item.permission_code
WHERE pack.organization_id IS NULL AND pack.kind = 'SYSTEM' AND pack.deleted_at IS NULL;

DROP TEMPORARY TABLE users_roadmap_sync_affected_users;
DROP TEMPORARY TABLE users_roadmap_sync_pack_permissions_to_add;
DROP TEMPORARY TABLE users_roadmap_sync_pack_permissions_to_remove;
