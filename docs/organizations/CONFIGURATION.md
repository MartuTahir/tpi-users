# Organization and permission configuration

## Users service

Users reads the person-permission catalogue from
`USERS_PERMISSIONS_CATALOG_PATH` (`users.permissions.catalog-path`). Compose
renders the file from the services' permission declarations and mounts it
read-only. An empty value leaves the catalogue empty and logs a warning; if a
path is configured, a missing or invalid file prevents startup. Without a
catalogue, no person permission is effective. See
[`permission-catalogue.md`](../runbooks/permission-catalogue.md).

The initial platform administrator uses these variables:

| Variable | Default | Behavior |
|---|---|---|
| `ADMIN_BOOTSTRAP_ENABLED` | `true` | Enables the idempotent bootstrap. |
| `ADMIN_BOOTSTRAP_EMAIL` | Development address | Required by the production profile; creates an account only if no active platform administrator exists. |
| `ADMIN_BOOTSTRAP_PASSWORD` | Empty | When empty, a one-time password is generated and shown once at startup; first login requires changing it. |
| `ADMIN_BOOTSTRAP_FIRST_NAMES` / `ADMIN_BOOTSTRAP_LAST_NAMES` | `Admin` / `Inicial` | Names for the initial account. |

The initial TUP organization administrator is optional and uses
`TUP_ADMIN_BOOTSTRAP_EMAIL`, `TUP_ADMIN_BOOTSTRAP_PASSWORD`,
`TUP_ADMIN_BOOTSTRAP_FIRST_NAMES`, and `TUP_ADMIN_BOOTSTRAP_LAST_NAMES`. It is
created only when an email is configured and no active TUP administrator exists;
the account receives the `ORG_ADMIN` factory pack. Configure its password from
the deployment's secret source. The TUP organization's `ACTIVE` status is
published at startup and uses the Redis contract in [`STATUS.md`](STATUS.md).

`ADMIN_BREAKGLASS_SECRET_HASH` configures platform recovery with a BCrypt hash.
Set the hash of the installation secret; never put the plaintext secret in
application configuration.

## Permission consumer settings

Users does not define `authz.mode`, `authz.cache.ttl`, or
`authz.cache.stale-grace`. Those properties belong to each application that
includes `authz-starter`: mode defaults to `off`, fresh cache TTL to `60s`, and
stale grace to `5m`. The consuming service owns its rollout mode and cache
settings; use the starter's [configuration guide](../../authz-starter/README.md#configuration)
and [`integrating-the-authz-starter.md`](../runbooks/integrating-the-authz-starter.md).
The gateway's organization-status cache is separate and has an approximately
three-second lifetime; see [`STATUS.md`](STATUS.md).

The internal user directory reads the gateway-validated `X-Organization-Id`
for search, identity lookup, and batch-by-id requests. Services assert it with
`?organization_id=`; a request without an organization is rejected with
`403 access-denied`, and the course `/by-emails` route follows the same rule.
No route accepts a caller-selected organization id in its body. Full CRUD, audit, history,
and whitelist isolation still depends on the resource guard and delegated
caller contract (O12/O20).
