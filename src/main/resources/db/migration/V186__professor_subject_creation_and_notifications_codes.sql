-- Professor creates subjects, chat/history codes for Notifications, and retirement of two Notifications codes.
-- Idempotent: every INSERT is IGNORE/guarded and every DELETE matches by code. Organization pack overrides keep
-- their own sets, except that retired codes are removed from them.
DROP TEMPORARY TABLE IF EXISTS users_batch_pack_permissions_to_add;
CREATE TEMPORARY TABLE users_batch_pack_permissions_to_add (
    pack_key VARCHAR(60) NOT NULL,
    holder_kind VARCHAR(20) NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    PRIMARY KEY (pack_key, permission_code)
) ENGINE=InnoDB;

INSERT INTO users_batch_pack_permissions_to_add (pack_key, holder_kind, permission_code)
VALUES
    ('STUDENT', 'ORGANIZATION', 'notifications.chat-directory.read'),
    ('STUDENT', 'ORGANIZATION', 'notifications.chat.clear'),
    ('PROFESSOR', 'ORGANIZATION', 'course.course-base.write'),
    ('PROFESSOR', 'ORGANIZATION', 'notifications.chat-directory.read'),
    ('PROFESSOR', 'ORGANIZATION', 'notifications.chat.clear'),
    ('GESTOR', 'ORGANIZATION', 'notifications.moderation-history.read'),
    ('ADMIN', 'ORGANIZATION', 'notifications.chat-directory.read'),
    ('ADMIN', 'ORGANIZATION', 'notifications.chat.clear'),
    ('ADMIN', 'ORGANIZATION', 'notifications.moderation-history.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'notifications.chat-directory.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'notifications.chat.clear'),
    ('ORG_ADMIN', 'ORGANIZATION', 'notifications.moderation-history.read');

DROP TEMPORARY TABLE IF EXISTS users_batch_retired_permissions;
CREATE TEMPORARY TABLE users_batch_retired_permissions (
    permission_code VARCHAR(120) NOT NULL PRIMARY KEY
) ENGINE=InnoDB;

INSERT INTO users_batch_retired_permissions (permission_code)
VALUES
    ('notifications.appeals.resolve'),
    ('notifications.incident.write');

-- Advance each affected account once, before the packs change.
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

INSERT IGNORE INTO users_batch_affected_users (user_id)
SELECT assignment.user_id
FROM user_pack_assignments AS assignment
JOIN permission_pack_items AS item ON item.pack_id = assignment.pack_id
JOIN users_batch_retired_permissions AS retired ON retired.permission_code = item.permission_code;

INSERT IGNORE INTO users_batch_affected_users (user_id)
SELECT grant_row.user_id
FROM user_permission_grants AS grant_row
JOIN users_batch_retired_permissions AS retired ON retired.permission_code = grant_row.permission_code;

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

DELETE item FROM permission_pack_items AS item
JOIN users_batch_retired_permissions AS retired ON retired.permission_code = item.permission_code;

DELETE override_item FROM organization_pack_override_items AS override_item
JOIN users_batch_retired_permissions AS retired ON retired.permission_code = override_item.permission_code;

DELETE grant_row FROM user_permission_grants AS grant_row
JOIN users_batch_retired_permissions AS retired ON retired.permission_code = grant_row.permission_code;

DROP TEMPORARY TABLE users_batch_affected_users;
DROP TEMPORARY TABLE users_batch_retired_permissions;
DROP TEMPORARY TABLE users_batch_pack_permissions_to_add;
