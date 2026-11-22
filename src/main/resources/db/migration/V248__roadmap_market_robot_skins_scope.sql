-- Lets the Roadmap service client check in Market that a student owns a robot skin before equipping it
-- (GET /api/market/students/{studentId}/robot-skins). Adds only the missing grant in place: the client id,
-- secret hash, token types and every other scope stay as they are. A no-op where the client does not
-- exist yet; running it twice changes nothing.
INSERT IGNORE INTO service_client_scopes (service_client_id, scope)
SELECT id, 'market.robot-skins.read'
FROM service_clients
WHERE client_id = 'roadmap-service'
  AND deleted_at IS NULL;
