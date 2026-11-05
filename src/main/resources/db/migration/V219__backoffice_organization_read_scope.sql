-- Lets the Backoffice service client read an organization's name (GET /api/users/organizations/{id})
-- to title its PDF reports. A no-op where the client does not exist yet; running it twice changes nothing.
INSERT IGNORE INTO service_client_scopes (service_client_id, scope)
SELECT id, 'users.organizations.read'
FROM service_clients
WHERE client_id = 'backoffice-service'
  AND deleted_at IS NULL;
