# Integrating a service with permissions

For a team that owns a service and has reached its wave. The starter's own README (`authz-starter/README.md`) documents
the library; this page is the order of the work and what the platform already gives you.

## What the platform gives you

| Piece | Where | What it does |
|---|---|---|
| The catalogue | `registry/services.yml` in compose, key `permissions` | The closed list of permissions. You add yours; compose validates and renders them |
| The endpoint | `GET /api/users/internal/authz/users/{id}/permissions` (through the gateway) | Effective permissions of one account. Only a service token with scope `users.authz.read` and Users as audience |
| The URL | `USERS_AUTHZ_BASE_URL`, set by compose for every service that lists `users.authz.read` in `needs` | The base the starter appends the path to |
| The event | `PERMISSIONS_CHANGED` on `users.events` | Tells every replica to drop what it cached; it never carries permissions |
| The starter | `authz-starter/` in `tpi-users` | `@RequirePermission`, the cache, the invalidation and the decision log |

## Order of the work

1. **Declare your permissions** in `registry/services.yml`, under your service, with one pull request per team rebased before
   merge. Form `service.entity.action`, three lowercase parts, `read` and `write`; a third action needs a `reason`. The first
   part is your segment. No code may equal one of your service scopes. See `docs/permissions.md` of compose.
2. **Ask for the scope**: add `users.authz.read` to your `needs`. Compose then sets `USERS_AUTHZ_BASE_URL` and seeds your
   client.
3. **Add the starter** in mode `off` and provide a `ServiceTokenProvider` that returns your own service token (Users audience,
   scope `users.authz.read`; never a person's credential).
4. **Annotate the endpoints** with `@RequirePermission(value, legacyRoles = ...)` and delete the old role annotation. Pass the
   organization of the **row** (never of the request) to `ResourceOrgGuard` and make its 404 the same as your missing-row 404.
5. **Run in `shadow`**: the role decides and every difference is logged as `authz.shadow.diff`. Review each difference. A
   current bug is not turned into a permission.
6. **Switch to `on`** in TUP and keep the equivalence table of your service as evidence in the pull request.
7. **Enable the invalidation** with a group id that is unique per replica, for example
   `${spring.application.name}-authz-${INSTANCE_ID}`.

## Rules that do not bend

- Permissions never travel in a token, a cookie or a header. You ask Users and cache for 60 seconds.
- Users is down: the cache serves up to 5 more minutes, then you deny. Reversals, exports and downloads get no grace.
- The scope says which service may ask; the permission says which person may act.
- Hiding a control in the frontend is not authorization. Your backend validates every request.
- An account of a platform in a support session answers with the granted organization and read permissions only; you do
  not need to read the `support` mark.

## Checking your work

- Your permissions are in the generated catalogue: `registry/generated/permissions.json` in compose.
- Ask for the account's snapshot with a service token to compare it with what your endpoints allow.
