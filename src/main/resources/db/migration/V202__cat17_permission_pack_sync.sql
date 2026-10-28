-- Synchronize CAT17 FactoryPack defaults to the pinned TUP permission matrix.
-- This only changes system pack contents; organization overrides, custom packs, and direct grants are preserved.
DROP TEMPORARY TABLE IF EXISTS users_cat17_pack_permissions_to_add;
CREATE TEMPORARY TABLE users_cat17_pack_permissions_to_add (
    pack_key VARCHAR(60) NOT NULL,
    holder_kind VARCHAR(20) NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    PRIMARY KEY (pack_key, permission_code)
) ENGINE=InnoDB;

DROP TEMPORARY TABLE IF EXISTS users_cat17_pack_permissions_to_remove;
CREATE TEMPORARY TABLE users_cat17_pack_permissions_to_remove (
    pack_key VARCHAR(60) NOT NULL,
    holder_kind VARCHAR(20) NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    PRIMARY KEY (pack_key, permission_code)
) ENGINE=InnoDB;

INSERT INTO users_cat17_pack_permissions_to_add (pack_key, holder_kind, permission_code)
VALUES
    ('STUDENT', 'ORGANIZATION', 'accounting.account-self.read'),
    ('STUDENT', 'ORGANIZATION', 'accounting.coins-self.read'),
    ('STUDENT', 'ORGANIZATION', 'accounting.inventory-self.read'),
    ('STUDENT', 'ORGANIZATION', 'accounting.inventory-summary.read'),
    ('STUDENT', 'ORGANIZATION', 'engine-challenge.attempt-history.read'),
    ('STUDENT', 'ORGANIZATION', 'notifications.chat-history.read'),
    ('STUDENT', 'ORGANIZATION', 'practical-challenge.my-attempt.read'),
    ('STUDENT', 'ORGANIZATION', 'roadmap.cohort-progress.read'),
    ('STUDENT', 'ORGANIZATION', 'roadmap.reading.write'),
    ('PROFESSOR', 'ORGANIZATION', 'engine-challenge.attempt-history.read'),
    ('PROFESSOR', 'ORGANIZATION', 'notifications.chat-history.read'),
    ('PROFESSOR', 'ORGANIZATION', 'notifications.poll-voters.read'),
    ('PROFESSOR', 'ORGANIZATION', 'notifications.retained-chat.read'),
    ('PROFESSOR', 'ORGANIZATION', 'practical-challenge.course-attempt-summary.read'),
    ('PROFESSOR', 'ORGANIZATION', 'roadmap.challenge-window.read'),
    ('PROFESSOR', 'ORGANIZATION', 'roadmap.cohort-progress.read'),
    ('PROFESSOR', 'ORGANIZATION', 'roadmap.dashboard.read'),
    ('PROFESSOR', 'ORGANIZATION', 'roadmap.editor.read'),
    ('GESTOR', 'ORGANIZATION', 'course.memberships.replay'),
    ('GESTOR', 'ORGANIZATION', 'engine-challenge.attempt-history.read'),
    ('GESTOR', 'ORGANIZATION', 'engine-challenge.course-attempt.read'),
    ('GESTOR', 'ORGANIZATION', 'engine-challenge.progress.read'),
    ('GESTOR', 'ORGANIZATION', 'llm.evaluation.write'),
    ('GESTOR', 'ORGANIZATION', 'market.platform-sales.read'),
    ('GESTOR', 'ORGANIZATION', 'notifications.chat-history.read'),
    ('GESTOR', 'ORGANIZATION', 'notifications.chat.clear'),
    ('GESTOR', 'ORGANIZATION', 'practical-challenge.course-attempt-summary.read'),
    ('GESTOR', 'ORGANIZATION', 'roadmap.badge.read'),
    ('GESTOR', 'ORGANIZATION', 'roadmap.badge.write'),
    ('GESTOR', 'ORGANIZATION', 'roadmap.cohort-progress.read'),
    ('GESTOR', 'ORGANIZATION', 'roadmap.cohort.read'),
    ('GESTOR', 'ORGANIZATION', 'roadmap.dashboard.read'),
    ('GESTOR', 'ORGANIZATION', 'roadmap.editor.read'),
    ('ADMIN', 'ORGANIZATION', 'accounting.inventory-summary.read'),
    ('ADMIN', 'ORGANIZATION', 'backoffice.audit.read'),
    ('ADMIN', 'ORGANIZATION', 'backoffice.org-reports.read'),
    ('ADMIN', 'ORGANIZATION', 'course.surveys.resend'),
    ('ADMIN', 'ORGANIZATION', 'engine-challenge.attempt-history.read'),
    ('ADMIN', 'ORGANIZATION', 'llm.budget-admin.write'),
    ('ADMIN', 'ORGANIZATION', 'llm.calibration-admin.read'),
    ('ADMIN', 'ORGANIZATION', 'llm.calibration-admin.write'),
    ('ADMIN', 'ORGANIZATION', 'llm.catalog.write'),
    ('ADMIN', 'ORGANIZATION', 'llm.consumption.write'),
    ('ADMIN', 'ORGANIZATION', 'llm.course-ai.read'),
    ('ADMIN', 'ORGANIZATION', 'llm.course-ai.write'),
    ('ADMIN', 'ORGANIZATION', 'llm.policy.write'),
    ('ADMIN', 'ORGANIZATION', 'llm.provider.write'),
    ('ADMIN', 'ORGANIZATION', 'llm.rag-admin.read'),
    ('ADMIN', 'ORGANIZATION', 'llm.rag-admin.write'),
    ('ADMIN', 'ORGANIZATION', 'llm.rubric-template.read'),
    ('ADMIN', 'ORGANIZATION', 'llm.rubric-template.write'),
    ('ADMIN', 'ORGANIZATION', 'llm.skill-admin.write'),
    ('ADMIN', 'ORGANIZATION', 'market.platform-sales.read'),
    ('ADMIN', 'ORGANIZATION', 'notifications.chat-history.read'),
    ('ADMIN', 'ORGANIZATION', 'notifications.course-room.reconcile'),
    ('ADMIN', 'ORGANIZATION', 'notifications.poll-voters.read'),
    ('ADMIN', 'ORGANIZATION', 'notifications.retained-chat.read'),
    ('ADMIN', 'ORGANIZATION', 'notifications.retention.read'),
    ('ADMIN', 'ORGANIZATION', 'practical-challenge.course-attempt-summary.read'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.challenge-window.read'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.cohort-admin.read'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.cohort-progress.read'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.cohort.read'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.dashboard.read'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.editor.read'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.outbox.write'),
    ('ADMIN', 'ORGANIZATION', 'roadmap.reading.write'),
    ('ADMIN', 'ORGANIZATION', 'users.legal-terms.read'),
    ('ADMIN', 'ORGANIZATION', 'users.legal-terms.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'accounting.inventory-summary.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'backoffice.audit.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'backoffice.org-reports.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'course.surveys.resend'),
    ('ORG_ADMIN', 'ORGANIZATION', 'engine-challenge.attempt-history.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'llm.budget-admin.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'llm.calibration-admin.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'llm.calibration-admin.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'llm.catalog.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'llm.consumption.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'llm.course-ai.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'llm.course-ai.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'llm.policy.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'llm.provider.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'llm.rag-admin.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'llm.rag-admin.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'llm.rubric-template.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'llm.rubric-template.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'llm.skill-admin.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'market.platform-sales.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'notifications.chat-history.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'notifications.course-room.reconcile'),
    ('ORG_ADMIN', 'ORGANIZATION', 'notifications.poll-voters.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'notifications.retained-chat.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'notifications.retention.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'practical-challenge.course-attempt-summary.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.challenge-window.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.cohort-admin.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.cohort-progress.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.cohort.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.dashboard.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.editor.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.outbox.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'roadmap.reading.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'users.legal-terms.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'users.legal-terms.write'),
    ('PLATFORM_SUPER_ADMIN', 'PLATFORM', 'backoffice.git.write'),
    ('PLATFORM_SUPER_ADMIN', 'PLATFORM', 'backoffice.global-parameters.read'),
    ('PLATFORM_SUPER_ADMIN', 'PLATFORM', 'platform.base-packs.write'),
    ('PLATFORM_SUPER_ADMIN', 'PLATFORM', 'users.platform-settings.write');

INSERT INTO users_cat17_pack_permissions_to_remove (pack_key, holder_kind, permission_code)
VALUES
    ('STUDENT', 'ORGANIZATION', 'accounting.accounts.read'),
    ('STUDENT', 'ORGANIZATION', 'accounting.coins.read'),
    ('STUDENT', 'ORGANIZATION', 'accounting.inventory.read'),
    ('PROFESSOR', 'ORGANIZATION', 'llm.moderation.read'),
    ('PROFESSOR', 'ORGANIZATION', 'llm.moderation.write'),
    ('PROFESSOR', 'ORGANIZATION', 'roadmap.badge.read'),
    ('GESTOR', 'ORGANIZATION', 'llm.moderation.read'),
    ('GESTOR', 'ORGANIZATION', 'market.goal.read'),
    ('GESTOR', 'ORGANIZATION', 'roadmap.progress.read'),
    ('PLATFORM_SUPER_ADMIN', 'PLATFORM', 'backoffice.audit.read'),
    ('PLATFORM_SUPER_ADMIN', 'PLATFORM', 'llm.catalog.write'),
    ('PLATFORM_SUPER_ADMIN', 'PLATFORM', 'llm.consumption.write'),
    ('PLATFORM_SUPER_ADMIN', 'PLATFORM', 'llm.policy.write'),
    ('PLATFORM_SUPER_ADMIN', 'PLATFORM', 'llm.provider.write');

DROP TEMPORARY TABLE IF EXISTS users_cat17_affected_users;
CREATE TEMPORARY TABLE users_cat17_affected_users (
    user_id CHAR(36) NOT NULL PRIMARY KEY
) ENGINE=InnoDB;

INSERT IGNORE INTO users_cat17_affected_users (user_id)
SELECT assignment.user_id
FROM permission_packs AS pack
JOIN user_pack_assignments AS assignment ON assignment.pack_id = pack.id
JOIN users_cat17_pack_permissions_to_add AS expected
    ON expected.pack_key = pack.pack_key AND expected.holder_kind = pack.holder_kind
LEFT JOIN permission_pack_items AS item
    ON item.pack_id = pack.id AND item.permission_code = expected.permission_code
WHERE pack.organization_id IS NULL AND pack.kind = 'SYSTEM' AND pack.deleted_at IS NULL AND item.pack_id IS NULL
UNION
SELECT assignment.user_id
FROM permission_packs AS pack
JOIN user_pack_assignments AS assignment ON assignment.pack_id = pack.id
JOIN users_cat17_pack_permissions_to_remove AS expected
    ON expected.pack_key = pack.pack_key AND expected.holder_kind = pack.holder_kind
JOIN permission_pack_items AS item
    ON item.pack_id = pack.id AND item.permission_code = expected.permission_code
WHERE pack.organization_id IS NULL AND pack.kind = 'SYSTEM' AND pack.deleted_at IS NULL;

INSERT INTO account_access_versions (user_id, version, updated_at)
SELECT user_id, 1, UTC_TIMESTAMP(6)
FROM users_cat17_affected_users
ON DUPLICATE KEY UPDATE
    version = account_access_versions.version + 1,
    updated_at = UTC_TIMESTAMP(6);

INSERT IGNORE INTO permission_pack_items (pack_id, permission_code)
SELECT pack.id, expected.permission_code
FROM permission_packs AS pack
JOIN users_cat17_pack_permissions_to_add AS expected
    ON expected.pack_key = pack.pack_key AND expected.holder_kind = pack.holder_kind
WHERE pack.organization_id IS NULL AND pack.kind = 'SYSTEM' AND pack.deleted_at IS NULL;

DELETE item
FROM permission_pack_items AS item
JOIN permission_packs AS pack ON pack.id = item.pack_id
JOIN users_cat17_pack_permissions_to_remove AS expected
    ON expected.pack_key = pack.pack_key
   AND expected.holder_kind = pack.holder_kind
   AND expected.permission_code = item.permission_code
WHERE pack.organization_id IS NULL AND pack.kind = 'SYSTEM' AND pack.deleted_at IS NULL;

DROP TEMPORARY TABLE users_cat17_affected_users;
DROP TEMPORARY TABLE users_cat17_pack_permissions_to_add;
DROP TEMPORARY TABLE users_cat17_pack_permissions_to_remove;
