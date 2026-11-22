-- Lets the Practical service client read and equip a student's robot skin in Roadmap
-- (GET/PUT /api/roadmap/students/{studentId}/robot-skin) and read the owned skins in Market
-- (GET /api/market/students/{studentId}/robot-skins) for the desktop robot-skin bridge.
-- Adds only the missing grants in place: the client id, secret hash, token types and every other
-- scope stay as they are. A no-op where the client does not exist yet; running it twice changes nothing.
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
