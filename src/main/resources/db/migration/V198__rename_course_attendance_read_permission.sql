-- Rename the person permission course.attendance.read to course.attendances.read, plural like course.enrollments.read.
-- The course.attendance.read service scope (notifications reading the weekly attendance) is not changed.
DROP TEMPORARY TABLE IF EXISTS users_course_attendance_permission_users;
CREATE TEMPORARY TABLE users_course_attendance_permission_users (
    user_id CHAR(36) NOT NULL PRIMARY KEY
) ENGINE=InnoDB;

INSERT IGNORE INTO users_course_attendance_permission_users (user_id)
SELECT assignment.user_id
FROM user_pack_assignments AS assignment
JOIN permission_pack_items AS item ON item.pack_id = assignment.pack_id
WHERE item.permission_code = 'course.attendance.read';

INSERT IGNORE INTO users_course_attendance_permission_users (user_id)
SELECT user_id
FROM user_permission_grants
WHERE permission_code = 'course.attendance.read';

-- System pack overrides of an organization hold their own copy of the code.
INSERT IGNORE INTO users_course_attendance_permission_users (user_id)
SELECT assignment.user_id
FROM organization_pack_overrides AS override
JOIN organization_pack_override_items AS item ON item.override_id = override.id
JOIN user_pack_assignments AS assignment ON assignment.pack_id = override.pack_id
WHERE item.permission_code = 'course.attendance.read';

INSERT INTO account_access_versions (user_id, version, updated_at)
SELECT user_id, 1, CURRENT_TIMESTAMP(6)
FROM users_course_attendance_permission_users
ON DUPLICATE KEY UPDATE
    version = account_access_versions.version + 1,
    updated_at = VALUES(updated_at);

-- Preserve custom-pack entries even if the destination code already exists.
INSERT IGNORE INTO permission_pack_items (pack_id, permission_code)
SELECT pack_id, 'course.attendances.read'
FROM permission_pack_items
WHERE permission_code = 'course.attendance.read';

DELETE FROM permission_pack_items
WHERE permission_code = 'course.attendance.read';

-- Preserve the stricter DENY if both codes are already granted to an account.
INSERT INTO user_permission_grants (user_id, permission_code, effect, created_by_user_id, created_at)
SELECT source_grant.user_id, 'course.attendances.read', source_grant.effect,
       source_grant.created_by_user_id, source_grant.created_at
FROM user_permission_grants AS source_grant
WHERE source_grant.permission_code = 'course.attendance.read'
ON DUPLICATE KEY UPDATE
    created_by_user_id = CASE
        WHEN user_permission_grants.effect = 'DENY' THEN user_permission_grants.created_by_user_id
        WHEN VALUES(effect) = 'DENY' OR VALUES(created_at) > user_permission_grants.created_at
            THEN VALUES(created_by_user_id)
        ELSE user_permission_grants.created_by_user_id
    END,
    created_at = CASE
        WHEN user_permission_grants.effect = 'DENY' THEN user_permission_grants.created_at
        WHEN VALUES(effect) = 'DENY' OR VALUES(created_at) > user_permission_grants.created_at
            THEN VALUES(created_at)
        ELSE user_permission_grants.created_at
    END,
    effect = CASE
        WHEN user_permission_grants.effect = 'DENY' OR VALUES(effect) = 'DENY' THEN 'DENY'
        ELSE 'ALLOW'
    END;

DELETE FROM user_permission_grants
WHERE permission_code = 'course.attendance.read';

-- Preserve organization overrides even if the destination code already exists.
INSERT IGNORE INTO organization_pack_override_items (override_id, permission_code)
SELECT override_id, 'course.attendances.read'
FROM organization_pack_override_items
WHERE permission_code = 'course.attendance.read';

DELETE FROM organization_pack_override_items
WHERE permission_code = 'course.attendance.read';

DROP TEMPORARY TABLE users_course_attendance_permission_users;
