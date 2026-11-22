-- Robot-skin grants, added in place: the client id, secret hash, token types and every other scope
-- stay as they are. A no-op where a client does not exist yet; running it twice changes nothing.

-- Practical's robot-skin bridge reads and equips a student's robot skin in Roadmap
-- (GET/PUT /api/roadmap/students/{studentId}/robot-skin) and reads the owned skins in Market
-- (GET /api/market/students/{studentId}/robot-skins).
INSERT IGNORE INTO service_client_scopes (service_client_id, scope)
SELECT c.id, new_scope.scope
FROM service_clients c
JOIN (
    SELECT 'roadmap.robot-skins.read' AS scope
    UNION ALL SELECT 'roadmap.robot-skins.write'
    UNION ALL SELECT 'market.robot-skins.read'
) AS new_scope
WHERE c.client_id = 'practical-challenge-service'
  AND c.deleted_at IS NULL;

-- Roadmap checks in Market that the student owns a skin before equipping it.
INSERT IGNORE INTO service_client_scopes (service_client_id, scope)
SELECT id, 'market.robot-skins.read'
FROM service_clients
WHERE client_id = 'roadmap-service'
  AND deleted_at IS NULL;
