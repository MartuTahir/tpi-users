-- Synchronize CAT18 FactoryPack defaults to the pinned TUP permission matrix.
-- This only changes system pack contents; organization overrides, custom packs, and direct grants are preserved.
DROP TEMPORARY TABLE IF EXISTS users_cat18_pack_permissions_to_add;
CREATE TEMPORARY TABLE users_cat18_pack_permissions_to_add (
    pack_key VARCHAR(60) NOT NULL,
    holder_kind VARCHAR(20) NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    PRIMARY KEY (pack_key, permission_code)
) ENGINE=InnoDB;

DROP TEMPORARY TABLE IF EXISTS users_cat18_pack_permissions_to_remove;
CREATE TEMPORARY TABLE users_cat18_pack_permissions_to_remove (
    pack_key VARCHAR(60) NOT NULL,
    holder_kind VARCHAR(20) NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    PRIMARY KEY (pack_key, permission_code)
) ENGINE=InnoDB;

INSERT INTO users_cat18_pack_permissions_to_add (pack_key, holder_kind, permission_code)
VALUES
    ('STUDENT', 'ORGANIZATION', 'accounting.lives-self.read'),
    ('STUDENT', 'ORGANIZATION', 'course.cohort-parameters.read'),
    ('STUDENT', 'ORGANIZATION', 'course.cohort.configure'),
    ('STUDENT', 'ORGANIZATION', 'course.cohort.write'),
    ('STUDENT', 'ORGANIZATION', 'course.content-repository.write'),
    ('STUDENT', 'ORGANIZATION', 'course.enrollments.read'),
    ('STUDENT', 'ORGANIZATION', 'course.section-settings.write'),
    ('PROFESSOR', 'ORGANIZATION', 'backoffice.alerts.write'),
    ('PROFESSOR', 'ORGANIZATION', 'course.cohort-creation.write'),
    ('PROFESSOR', 'ORGANIZATION', 'course.cohort-git.read'),
    ('PROFESSOR', 'ORGANIZATION', 'course.cohort-parameters.read'),
    ('PROFESSOR', 'ORGANIZATION', 'course.cohort-summary.read'),
    ('PROFESSOR', 'ORGANIZATION', 'course.content-repository.write'),
    ('PROFESSOR', 'ORGANIZATION', 'course.effective-restrictions.read'),
    ('PROFESSOR', 'ORGANIZATION', 'course.section-settings.write'),
    ('GESTOR', 'ORGANIZATION', 'course.cohort-creation.write'),
    ('GESTOR', 'ORGANIZATION', 'course.cohort-git.read'),
    ('GESTOR', 'ORGANIZATION', 'course.cohort-parameters.read'),
    ('GESTOR', 'ORGANIZATION', 'course.cohort-professors.read'),
    ('GESTOR', 'ORGANIZATION', 'course.cohort-summary.read'),
    ('GESTOR', 'ORGANIZATION', 'course.content-repository.write'),
    ('GESTOR', 'ORGANIZATION', 'course.effective-restrictions.read'),
    ('GESTOR', 'ORGANIZATION', 'course.section-settings.write'),
    ('ADMIN', 'ORGANIZATION', 'backoffice.alert-history.read'),
    ('ADMIN', 'ORGANIZATION', 'backoffice.alert-management.write'),
    ('ADMIN', 'ORGANIZATION', 'backoffice.csat-platform.read'),
    ('ADMIN', 'ORGANIZATION', 'backoffice.report-contracts.read'),
    ('ADMIN', 'ORGANIZATION', 'course.cohort-git.read'),
    ('ADMIN', 'ORGANIZATION', 'course.cohort-parameters.read'),
    ('ADMIN', 'ORGANIZATION', 'course.cohort-professors.read'),
    ('ADMIN', 'ORGANIZATION', 'course.cohort-summary.read'),
    ('ADMIN', 'ORGANIZATION', 'course.content-audit.read'),
    ('ADMIN', 'ORGANIZATION', 'course.content-repository.write'),
    ('ADMIN', 'ORGANIZATION', 'course.content.read'),
    ('ADMIN', 'ORGANIZATION', 'course.effective-restrictions.read'),
    ('ADMIN', 'ORGANIZATION', 'course.section-settings.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'backoffice.alert-history.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'backoffice.alert-management.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'backoffice.csat-platform.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'backoffice.report-contracts.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'course.cohort-git.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'course.cohort-parameters.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'course.cohort-professors.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'course.cohort-summary.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'course.content-audit.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'course.content-repository.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'course.content.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'course.effective-restrictions.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'course.section-settings.write');

INSERT INTO users_cat18_pack_permissions_to_remove (pack_key, holder_kind, permission_code)
VALUES
    ('STUDENT', 'ORGANIZATION', 'accounting.lives.read'),
    ('GESTOR', 'ORGANIZATION', 'backoffice.alerts.read'),
    ('GESTOR', 'ORGANIZATION', 'backoffice.reports.read'),
    ('ADMIN', 'ORGANIZATION', 'course.cohort.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'course.cohort.write');

DROP TEMPORARY TABLE IF EXISTS users_cat18_affected_users;
CREATE TEMPORARY TABLE users_cat18_affected_users (
    user_id CHAR(36) NOT NULL PRIMARY KEY
) ENGINE=InnoDB;

INSERT IGNORE INTO users_cat18_affected_users (user_id)
SELECT assignment.user_id
FROM permission_packs AS pack
JOIN user_pack_assignments AS assignment ON assignment.pack_id = pack.id
JOIN users_cat18_pack_permissions_to_add AS expected
    ON expected.pack_key = pack.pack_key AND expected.holder_kind = pack.holder_kind
LEFT JOIN permission_pack_items AS item
    ON item.pack_id = pack.id AND item.permission_code = expected.permission_code
WHERE pack.organization_id IS NULL AND pack.kind = 'SYSTEM' AND pack.deleted_at IS NULL AND item.pack_id IS NULL
UNION
SELECT assignment.user_id
FROM permission_packs AS pack
JOIN user_pack_assignments AS assignment ON assignment.pack_id = pack.id
JOIN users_cat18_pack_permissions_to_remove AS expected
    ON expected.pack_key = pack.pack_key AND expected.holder_kind = pack.holder_kind
JOIN permission_pack_items AS item
    ON item.pack_id = pack.id AND item.permission_code = expected.permission_code
WHERE pack.organization_id IS NULL AND pack.kind = 'SYSTEM' AND pack.deleted_at IS NULL;

INSERT INTO account_access_versions (user_id, version, updated_at)
SELECT user_id, 1, UTC_TIMESTAMP(6)
FROM users_cat18_affected_users
ON DUPLICATE KEY UPDATE
    version = account_access_versions.version + 1,
    updated_at = UTC_TIMESTAMP(6);

INSERT IGNORE INTO permission_pack_items (pack_id, permission_code)
SELECT pack.id, expected.permission_code
FROM permission_packs AS pack
JOIN users_cat18_pack_permissions_to_add AS expected
    ON expected.pack_key = pack.pack_key AND expected.holder_kind = pack.holder_kind
WHERE pack.organization_id IS NULL AND pack.kind = 'SYSTEM' AND pack.deleted_at IS NULL;

DELETE item
FROM permission_pack_items AS item
JOIN permission_packs AS pack ON pack.id = item.pack_id
JOIN users_cat18_pack_permissions_to_remove AS expected
    ON expected.pack_key = pack.pack_key
   AND expected.holder_kind = pack.holder_kind
   AND expected.permission_code = item.permission_code
WHERE pack.organization_id IS NULL AND pack.kind = 'SYSTEM' AND pack.deleted_at IS NULL;

DROP TEMPORARY TABLE users_cat18_affected_users;
DROP TEMPORARY TABLE users_cat18_pack_permissions_to_add;
DROP TEMPORARY TABLE users_cat18_pack_permissions_to_remove;
