-- Retire market.assigned-market.read and market.offer-status.write.
-- Market removed the endpoints they guarded (GET /api/market/courses "Mis mercados" and the offer status PATCH
-- endpoints), so no service checks these codes any more and they left the registry and the factory packs.
-- The seeder is additive and never removes a pair, so the stored grants are removed here: system and custom pack
-- items, organization pack overrides and direct account grants. Running it twice changes nothing.
-- permission_catalog_seen_codes is deliberately left alone: it is an append-only ledger (see V200).
DROP TEMPORARY TABLE IF EXISTS users_retired_market_permission_users;
CREATE TEMPORARY TABLE users_retired_market_permission_users (
    user_id CHAR(36) NOT NULL PRIMARY KEY
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT IGNORE INTO users_retired_market_permission_users (user_id)
SELECT assignment.user_id
FROM user_pack_assignments AS assignment
JOIN permission_pack_items AS item ON item.pack_id = assignment.pack_id
WHERE item.permission_code IN ('market.assigned-market.read', 'market.offer-status.write');

INSERT IGNORE INTO users_retired_market_permission_users (user_id)
SELECT user_id
FROM user_permission_grants
WHERE permission_code IN ('market.assigned-market.read', 'market.offer-status.write');

-- System pack overrides of an organization hold their own copy of the code.
INSERT IGNORE INTO users_retired_market_permission_users (user_id)
SELECT assignment.user_id
FROM organization_pack_overrides AS override
JOIN organization_pack_override_items AS item ON item.override_id = override.id
JOIN user_pack_assignments AS assignment ON assignment.pack_id = override.pack_id
WHERE item.permission_code IN ('market.assigned-market.read', 'market.offer-status.write');

-- The temporary table only holds the input set: it is session-local and is recreated on retry. Every real-table
-- change is one transaction, so a failure leaves either the whole retirement or none of it.
START TRANSACTION;

-- Bump before deleting inside the same transaction: a holder never sees a stale cached permission after the commit.
INSERT INTO account_access_versions (user_id, version, updated_at)
SELECT user_id, 1, UTC_TIMESTAMP(6)
FROM users_retired_market_permission_users
ON DUPLICATE KEY UPDATE
    version = account_access_versions.version + 1,
    updated_at = UTC_TIMESTAMP(6);

DELETE FROM permission_pack_items
WHERE permission_code IN ('market.assigned-market.read', 'market.offer-status.write');

DELETE FROM user_permission_grants
WHERE permission_code IN ('market.assigned-market.read', 'market.offer-status.write');

DELETE FROM organization_pack_override_items
WHERE permission_code IN ('market.assigned-market.read', 'market.offer-status.write');

COMMIT;

DROP TEMPORARY TABLE users_retired_market_permission_users;
