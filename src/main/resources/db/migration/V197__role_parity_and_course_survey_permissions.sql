-- Role parity and the new Courses codes (B1 role matrix, C4 level 1 and C2).
-- 1. Parity with develop's roles: GESTOR could do, and now gets, the write side of the LLM budget, calibration,
--    golden set, provider credential, RAG, rubric and skill codes, and PROFESSOR gets the report templates
--    (backoffice.reports.write).
-- 2. Courses' survey, professor-invitation, GitHub installation, institution lookup and invitation endpoints, guarded
--    only by roles in develop, get organization-scoped codes granted to the system packs of those roles
--    (ORG_ADMIN shares ADMIN's set): surveys.read to ADMIN, GESTOR and PROFESSOR, surveys.write to ADMIN and GESTOR,
--    surveys.respond to STUDENT, professor-invitation.write to GESTOR, git-installation.write and invitations.write to
--    GESTOR and PROFESSOR, institution.read and invitations.read to ADMIN, GESTOR and PROFESSOR.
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
    ('STUDENT', 'ORGANIZATION', 'course.surveys.respond'),
    ('PROFESSOR', 'ORGANIZATION', 'backoffice.reports.write'),
    ('PROFESSOR', 'ORGANIZATION', 'course.git-installation.write'),
    ('PROFESSOR', 'ORGANIZATION', 'course.institution.read'),
    ('PROFESSOR', 'ORGANIZATION', 'course.invitations.read'),
    ('PROFESSOR', 'ORGANIZATION', 'course.invitations.write'),
    ('PROFESSOR', 'ORGANIZATION', 'course.surveys.read'),
    ('GESTOR', 'ORGANIZATION', 'course.git-installation.write'),
    ('GESTOR', 'ORGANIZATION', 'course.institution.read'),
    ('GESTOR', 'ORGANIZATION', 'course.invitations.read'),
    ('GESTOR', 'ORGANIZATION', 'course.invitations.write'),
    ('GESTOR', 'ORGANIZATION', 'course.professor-invitation.write'),
    ('GESTOR', 'ORGANIZATION', 'course.surveys.read'),
    ('GESTOR', 'ORGANIZATION', 'course.surveys.write'),
    ('GESTOR', 'ORGANIZATION', 'llm.budget.write'),
    ('GESTOR', 'ORGANIZATION', 'llm.calibration.write'),
    ('GESTOR', 'ORGANIZATION', 'llm.golden-set.write'),
    ('GESTOR', 'ORGANIZATION', 'llm.provider-credential.write'),
    ('GESTOR', 'ORGANIZATION', 'llm.rag.write'),
    ('GESTOR', 'ORGANIZATION', 'llm.rubric.write'),
    ('GESTOR', 'ORGANIZATION', 'llm.skill.write'),
    ('ADMIN', 'ORGANIZATION', 'course.institution.read'),
    ('ADMIN', 'ORGANIZATION', 'course.invitations.read'),
    ('ADMIN', 'ORGANIZATION', 'course.surveys.read'),
    ('ADMIN', 'ORGANIZATION', 'course.surveys.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'course.institution.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'course.invitations.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'course.surveys.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'course.surveys.write');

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
