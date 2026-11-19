-- Add the remaining service permissions from the package matrix.
-- Advance each assigned account once when a system factory pack gains permissions.
DROP TEMPORARY TABLE IF EXISTS users_service_pack_permissions_to_add;
CREATE TEMPORARY TABLE users_service_pack_permissions_to_add (
    pack_key VARCHAR(60) NOT NULL,
    holder_kind VARCHAR(20) NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    PRIMARY KEY (pack_key, permission_code)
) ENGINE=InnoDB;

INSERT INTO users_service_pack_permissions_to_add (pack_key, holder_kind, permission_code)
VALUES
    ('STUDENT', 'ORGANIZATION', 'market.assigned-market.read'),
    ('STUDENT', 'ORGANIZATION', 'market.auction.read'),
    ('STUDENT', 'ORGANIZATION', 'market.goal.contribute'),
    ('STUDENT', 'ORGANIZATION', 'market.goal.read'),
    ('STUDENT', 'ORGANIZATION', 'market.offer.read'),
    ('STUDENT', 'ORGANIZATION', 'market.order.cancel'),
    ('STUDENT', 'ORGANIZATION', 'market.order.purchase'),
    ('STUDENT', 'ORGANIZATION', 'market.order.read'),
    ('STUDENT', 'ORGANIZATION', 'market.order.stream'),
    ('STUDENT', 'ORGANIZATION', 'market.store.read'),
    ('STUDENT', 'ORGANIZATION', 'theoretical-challenge.attempt.read'),
    ('STUDENT', 'ORGANIZATION', 'theoretical-challenge.attempt.write'),
    ('PROFESSOR', 'ORGANIZATION', 'community.audit.read'),
    ('PROFESSOR', 'ORGANIZATION', 'market.assigned-market.read'),
    ('PROFESSOR', 'ORGANIZATION', 'market.auction.read'),
    ('PROFESSOR', 'ORGANIZATION', 'market.auction.write'),
    ('PROFESSOR', 'ORGANIZATION', 'market.catalog-management.read'),
    ('PROFESSOR', 'ORGANIZATION', 'market.goal-contributors.read'),
    ('PROFESSOR', 'ORGANIZATION', 'market.goal.read'),
    ('PROFESSOR', 'ORGANIZATION', 'market.goal.write'),
    ('PROFESSOR', 'ORGANIZATION', 'market.offer.read'),
    ('PROFESSOR', 'ORGANIZATION', 'market.offer.write'),
    ('PROFESSOR', 'ORGANIZATION', 'market.sales.read'),
    ('PROFESSOR', 'ORGANIZATION', 'market.template.read'),
    ('PROFESSOR', 'ORGANIZATION', 'theoretical-challenge.content.read'),
    ('PROFESSOR', 'ORGANIZATION', 'theoretical-challenge.content.write'),
    ('PROFESSOR', 'ORGANIZATION', 'theoretical-challenge.correction.read'),
    ('PROFESSOR', 'ORGANIZATION', 'theoretical-challenge.correction.write'),
    ('PROFESSOR', 'ORGANIZATION', 'theoretical-challenge.item.read'),
    ('PROFESSOR', 'ORGANIZATION', 'theoretical-challenge.item.write'),
    ('PROFESSOR', 'ORGANIZATION', 'theoretical-challenge.marketplace.read'),
    ('PROFESSOR', 'ORGANIZATION', 'theoretical-challenge.marketplace.write'),
    ('GESTOR', 'ORGANIZATION', 'community.audit.read'),
    ('GESTOR', 'ORGANIZATION', 'market.catalog-management.read'),
    ('GESTOR', 'ORGANIZATION', 'market.goal.write'),
    ('GESTOR', 'ORGANIZATION', 'market.offer-status.write'),
    ('GESTOR', 'ORGANIZATION', 'market.offer.read'),
    ('GESTOR', 'ORGANIZATION', 'market.offer.write'),
    ('GESTOR', 'ORGANIZATION', 'market.order.purchase'),
    ('GESTOR', 'ORGANIZATION', 'market.order.stream'),
    ('GESTOR', 'ORGANIZATION', 'market.sales.read'),
    ('GESTOR', 'ORGANIZATION', 'market.store.read'),
    ('GESTOR', 'ORGANIZATION', 'market.template.read'),
    ('ADMIN', 'ORGANIZATION', 'community.audit.read'),
    ('ADMIN', 'ORGANIZATION', 'market.auction.read'),
    ('ADMIN', 'ORGANIZATION', 'market.auction.write'),
    ('ADMIN', 'ORGANIZATION', 'market.catalog-management.read'),
    ('ADMIN', 'ORGANIZATION', 'market.goal-contributors.read'),
    ('ADMIN', 'ORGANIZATION', 'market.goal.read'),
    ('ADMIN', 'ORGANIZATION', 'market.goal.write'),
    ('ADMIN', 'ORGANIZATION', 'market.offer-status.write'),
    ('ADMIN', 'ORGANIZATION', 'market.offer.read'),
    ('ADMIN', 'ORGANIZATION', 'market.offer.write'),
    ('ADMIN', 'ORGANIZATION', 'market.order.purchase'),
    ('ADMIN', 'ORGANIZATION', 'market.order.stream'),
    ('ADMIN', 'ORGANIZATION', 'market.sales.read'),
    ('ADMIN', 'ORGANIZATION', 'market.store.read'),
    ('ADMIN', 'ORGANIZATION', 'market.template.read'),
    ('ADMIN', 'ORGANIZATION', 'notifications.mail-log.read'),
    ('ADMIN', 'ORGANIZATION', 'theoretical-challenge.anonymization.read'),
    ('ADMIN', 'ORGANIZATION', 'theoretical-challenge.anonymization.write'),
    ('ADMIN', 'ORGANIZATION', 'theoretical-challenge.correction.audit'),
    ('ORG_ADMIN', 'ORGANIZATION', 'community.audit.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'market.auction.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'market.auction.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'market.catalog-management.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'market.goal-contributors.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'market.goal.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'market.goal.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'market.offer-status.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'market.offer.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'market.offer.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'market.order.purchase'),
    ('ORG_ADMIN', 'ORGANIZATION', 'market.order.stream'),
    ('ORG_ADMIN', 'ORGANIZATION', 'market.sales.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'market.store.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'market.template.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'notifications.mail-log.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'theoretical-challenge.anonymization.read'),
    ('ORG_ADMIN', 'ORGANIZATION', 'theoretical-challenge.anonymization.write'),
    ('ORG_ADMIN', 'ORGANIZATION', 'theoretical-challenge.correction.audit'),
    ('PLATFORM_SUPER_ADMIN', 'PLATFORM', 'llm.catalog.read'),
    ('PLATFORM_SUPER_ADMIN', 'PLATFORM', 'llm.catalog.write'),
    ('PLATFORM_SUPER_ADMIN', 'PLATFORM', 'llm.consumption.read'),
    ('PLATFORM_SUPER_ADMIN', 'PLATFORM', 'llm.consumption.write'),
    ('PLATFORM_SUPER_ADMIN', 'PLATFORM', 'llm.policy.read'),
    ('PLATFORM_SUPER_ADMIN', 'PLATFORM', 'llm.policy.write'),
    ('PLATFORM_SUPER_ADMIN', 'PLATFORM', 'llm.provider.read'),
    ('PLATFORM_SUPER_ADMIN', 'PLATFORM', 'llm.provider.write');

INSERT INTO account_access_versions (user_id, version, updated_at)
SELECT DISTINCT assignment.user_id, 1, UTC_TIMESTAMP(6)
FROM permission_packs AS pack
JOIN user_pack_assignments AS assignment ON assignment.pack_id = pack.id
JOIN users_service_pack_permissions_to_add AS expected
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
JOIN users_service_pack_permissions_to_add AS expected
    ON expected.pack_key = pack.pack_key AND expected.holder_kind = pack.holder_kind
LEFT JOIN permission_pack_items AS item
    ON item.pack_id = pack.id AND item.permission_code = expected.permission_code
WHERE pack.organization_id IS NULL
  AND pack.kind = 'SYSTEM'
  AND pack.deleted_at IS NULL
  AND item.pack_id IS NULL;

DROP TEMPORARY TABLE users_service_pack_permissions_to_add;
