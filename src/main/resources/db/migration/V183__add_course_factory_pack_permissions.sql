-- Add the remaining Courses permissions from the package matrix.
-- Advance each assigned account once when a factory pack gains at least one permission.
DROP TEMPORARY TABLE IF EXISTS users_course_pack_permissions_to_add;
CREATE TEMPORARY TABLE users_course_pack_permissions_to_add (
    pack_key VARCHAR(60) NOT NULL,
    holder_kind VARCHAR(20) NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    PRIMARY KEY (pack_key, permission_code)
) ENGINE=InnoDB;

INSERT INTO users_course_pack_permissions_to_add (pack_key, holder_kind, permission_code)
VALUES
    ('STUDENT', 'ORGANIZATION', 'course.cohort.read'),
    ('STUDENT', 'ORGANIZATION', 'course.content.read'),
    ('STUDENT', 'ORGANIZATION', 'course.enrollment.self'),
    ('STUDENT', 'ORGANIZATION', 'course.progress.self'),
    ('PROFESSOR', 'ORGANIZATION', 'course.cohort.configure'),
    ('PROFESSOR', 'ORGANIZATION', 'course.cohort.read'),
    ('PROFESSOR', 'ORGANIZATION', 'course.content.read'),
    ('PROFESSOR', 'ORGANIZATION', 'course.content.write'),
    ('PROFESSOR', 'ORGANIZATION', 'course.course-base.read'),
    ('PROFESSOR', 'ORGANIZATION', 'course.enrollment.write'),
    ('PROFESSOR', 'ORGANIZATION', 'course.enrollments.read'),
    ('PROFESSOR', 'ORGANIZATION', 'course.groups.write'),
    ('GESTOR', 'ORGANIZATION', 'course.cohort.configure'),
    ('GESTOR', 'ORGANIZATION', 'course.cohort.read'),
    ('GESTOR', 'ORGANIZATION', 'course.cohort.write'),
    ('GESTOR', 'ORGANIZATION', 'course.content.read'),
    ('GESTOR', 'ORGANIZATION', 'course.content.write'),
    ('GESTOR', 'ORGANIZATION', 'course.course-base.read'),
    ('GESTOR', 'ORGANIZATION', 'course.course-base.write'),
    ('GESTOR', 'ORGANIZATION', 'course.enrollment.write'),
    ('GESTOR', 'ORGANIZATION', 'course.enrollments.read'),
    ('GESTOR', 'ORGANIZATION', 'course.groups.write'),
    ('GESTOR', 'ORGANIZATION', 'course.institution.write'),
    ('ADMIN', 'ORGANIZATION', 'course.cohort.read'),
    ('ADMIN', 'ORGANIZATION', 'course.cohort.write'),
    ('ADMIN', 'ORGANIZATION', 'course.course-base.read'),
    ('ADMIN', 'ORGANIZATION', 'course.course-base.write'),
    ('ADMIN', 'ORGANIZATION', 'course.enrollments.read'),
    ('ADMIN', 'ORGANIZATION', 'course.institution.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'course.cohort.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'course.cohort.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'course.course-base.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'course.course-base.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'course.enrollments.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'course.institution.write');

INSERT INTO account_access_versions (user_id, version, updated_at)
SELECT DISTINCT assignment.user_id, 1, UTC_TIMESTAMP(6)
FROM permission_packs AS pack
JOIN user_pack_assignments AS assignment ON assignment.pack_id = pack.id
JOIN users_course_pack_permissions_to_add AS expected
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
JOIN users_course_pack_permissions_to_add AS expected
    ON expected.pack_key = pack.pack_key AND expected.holder_kind = pack.holder_kind
LEFT JOIN permission_pack_items AS item
    ON item.pack_id = pack.id AND item.permission_code = expected.permission_code
WHERE pack.organization_id IS NULL
  AND pack.kind = 'SYSTEM'
  AND pack.deleted_at IS NULL
  AND item.pack_id IS NULL;

DROP TEMPORARY TABLE users_course_pack_permissions_to_add;
