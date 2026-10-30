# Organization Git permissions

Focal Users runbook for the Backoffice Git integration transition: what V210
changes, the read-only audit to run before the maintenance window, and how to
verify or recover the result. It does not claim that a migration, recipe, test
or deployment was run.

## Scope

- Person permission `backoffice.git.write` keeps its code, becomes
  `scope: organization`, and moves from `PLATFORM_SUPER_ADMIN` to `ADMIN`.
  `ORG_ADMIN` holds the same pair explicitly.
- M2M scope `backoffice.git.global-repository.read` is renamed in place to
  `backoffice.git.organization-repository.read`, audience
  `backoffice-service`, inside V210.
- Organization administrators manage their own onboarding requirement with
  `GET` and `PUT /api/users/me/organization/settings/git-link`. The request body
  is `{"git_link_required": boolean}`; the response also includes
  `organization_id`.
- Platform support reads or changes one organization's setting with
  `GET` and `PUT /api/users/platform/organizations/{id}/settings/git-link`,
  guarded by `platform.organization.read` or `platform.organization.write`.
- The `/me` response reports the current user's organization's setting. The
  browser must use that value for onboarding and must not cache a platform-wide
  default. New organizations start with `git_link_required=true`; existing
  organizations inherit the V122 value during V211.

## V210 migration

`src/main/resources/db/migration/V210__organization_git_permissions.sql` is a
forward-only, system-pack-only transition. It declares exactly three pairs:

| Pack | Kind | Change |
|---|---|---|
| `ADMIN` | `ORGANIZATION` | add `backoffice.git.write` |
| `ORG_ADMIN` | `ORGANIZATION` | add `backoffice.git.write` |
| `PLATFORM_SUPER_ADMIN` | `PLATFORM` | remove `backoffice.git.write` |

It also renames every `service_client_scopes` row that still holds the old M2M
scope and records the added pack pairs in `permission_catalog_seen_codes`, so an
administrator's later removal is not overridden by the next seeder run. It
touches only `permission_packs` rows with `kind = 'SYSTEM'`,
`organization_id IS NULL` and `deleted_at IS NULL`; it does not touch custom
packs, `organization_pack_override_items` or `user_permission_grants`.

On an empty database the seeder creates the packs with the new defaults:
`ADMIN` and `ORG_ADMIN` hold the code, `PLATFORM_SUPER_ADMIN` does not.

### Transaction and failure semantics

MySQL temporary tables are not rollbackable, but `CREATE TEMPORARY TABLE` does
**not** cause an implicit commit. V210 uses temporary tables only to prepare the
input sets, then runs **every real-table change** (access-version bump, item
insert/delete, seen rows, scope insert/delete) inside one explicit
`START TRANSACTION` … `COMMIT`. A failing statement rolls that whole region
back; the temporary sets are session-local and are rebuilt on retry.

`OrganizationGitPermissionsIT` proves this on MySQL: it injects a failing
statement just before `COMMIT` on a physical connection and asserts that items,
versions, seen rows and the client scope remain in the pre-V210 state.

The order is deliberate: the version bump happens first inside the transaction,
so after a commit no holder keeps a stale cached permission; the new M2M scope
is inserted before the old one is deleted, so a crash cannot leave a client with
neither.

If V210 fails, Flyway records the migration as failed and Users does not become
ready. Do **not** run `flyway repair` blindly or edit `flyway_schema_history`:
an owner must first diagnose the failure (SQL error, checksum, partial effects).
Never use repair to hide a checksum difference. Once the failure is understood,
fix the cause; V210 is idempotent and a retried run converges. V210 exists only
in this open PR: if a local database ran an earlier build, recreate that local
volume instead of repairing history.

### Verification

```sql
SELECT p.pack_key, p.holder_kind, i.permission_code
FROM permission_packs p
LEFT JOIN permission_pack_items i
  ON i.pack_id = p.id AND i.permission_code = 'backoffice.git.write'
WHERE p.kind = 'SYSTEM' AND p.organization_id IS NULL AND p.deleted_at IS NULL
ORDER BY p.pack_key;
```

Expected: the code for `ADMIN` and `ORG_ADMIN`; no code for
`PLATFORM_SUPER_ADMIN` or the other packs.

```sql
SELECT v.user_id, v.version
FROM account_access_versions v
JOIN user_pack_assignments a ON a.user_id = v.user_id
JOIN permission_packs p ON p.id = a.pack_id
WHERE p.pack_key IN ('ADMIN', 'ORG_ADMIN', 'PLATFORM_SUPER_ADMIN')
  AND p.kind = 'SYSTEM' AND p.organization_id IS NULL AND p.deleted_at IS NULL
ORDER BY v.user_id;
```

Compare with the backup taken before the window: each affected holder advanced
by at least one.

```sql
SELECT scope, COUNT(*) AS clients
FROM service_client_scopes
WHERE scope IN ('backoffice.git.global-repository.read',
                'backoffice.git.organization-repository.read')
GROUP BY scope;
```

Expected: no row for the old scope, and one new row per client that held it.

## Pre-deployment audit

V210 leaves direct grants alone. Because the code changes scope, a stored grant
can change meaning. Run this read-only audit before the window and keep the
output with the deployment record:

```sql
SELECT CASE WHEN u.organization_id IS NULL THEN 'PLATFORM' ELSE 'ORGANIZATION'
         END AS account_kind,
       g.effect,
       u.id AS user_id,
       u.email,
       u.organization_id,
       o.slug AS organization_slug,
       g.created_by_user_id,
       g.created_at,
       u.deleted_at
FROM user_permission_grants g
JOIN users u ON u.id = g.user_id
LEFT JOIN organizations o ON o.id = u.organization_id
WHERE g.permission_code = 'backoffice.git.write'
ORDER BY account_kind, g.effect, o.slug, u.email;
```

| Account kind | Effect | After V210 |
|---|---|---|
| Organization | `DENY` | Becomes active: the account loses the code even though `ADMIN` holds it. |
| Organization | `ALLOW` | Becomes active: the account gains the code even without the pack. |
| Platform | `ALLOW` | Stays stored but inert: a platform account cannot hold an organization-scoped code. |
| Platform | `DENY` | Stays inert; there was no institutional access to remove. |

Contact the organization administrators before the window. A `DENY` is an
intentional administrative decision: do not delete it. Re-run the audit after
the window; V210 changes no grant row, so every listed row must still be there.

Record the service clients that hold the old scope, which is the set V210
renames:

```sql
SELECT c.id AS service_client_id, c.client_id, c.description, s.scope
FROM service_clients c
JOIN service_client_scopes s ON s.service_client_id = c.id
WHERE s.scope = 'backoffice.git.global-repository.read'
ORDER BY c.client_id;
```

## Maintenance window and quiescence

This is a breaking contract change, not a dual-scope transition: the new
catalogue no longer declares the old M2M scope and there is no runtime fallback
that accepts both names. The old Backoffice image cannot run against renamed
clients. Deploy Users (new catalogue plus V210) and Backoffice in one
coordinated window.

The Flyway schema-history lock serializes **migrations only**; it does not stop
requests served by existing Users replicas. Before V210, quiesce **all** Users
replicas and all client/pack administration (not only Git M2M traffic). Do not
rely on the lock to prevent a request from observing a partially migrated state.
Back up the Identity database and record the deployed image digests first.

The audit queries are read-only and can run while serving.

## Recovery

The normal rollback is to restore the previous Users image and the Identity
database backup taken before the window. Never edit or delete an applied
migration.

If a database restore is not possible, use a reviewed per-client backup that
records whether each client held the old and/or the new scope. Take it before
the change, keep it with the deployment record, and never use a fixed,
destructively recreated snapshot table:

```sql
SELECT service_client_id,
       MAX(scope = 'backoffice.git.global-repository.read') AS had_old,
       MAX(scope = 'backoffice.git.organization-repository.read') AS had_new
FROM service_client_scopes
WHERE scope IN ('backoffice.git.global-repository.read',
                'backoffice.git.organization-repository.read')
GROUP BY service_client_id;
```

For an exceptional forward repair of clients that still hold the old scope,
load that reviewed backup into a table named for the window (create it once;
never `DROP TABLE IF EXISTS`) and run the two statements in one transaction:

```sql
START TRANSACTION;
INSERT IGNORE INTO service_client_scopes (service_client_id, scope)
SELECT service_client_id, 'backoffice.git.organization-repository.read'
FROM service_client_scope_rename_<window> WHERE had_old = 1;
DELETE s
FROM service_client_scopes s
JOIN service_client_scope_rename_<window> b ON b.service_client_id = s.service_client_id
WHERE s.scope = 'backoffice.git.global-repository.read' AND b.had_old = 1;
COMMIT;
```

To reverse a completed V210 without a database restore, re-add the old scope for
`had_old = 1` and delete the new scope **only where `had_new = 0`**, so a grant
that already existed before the window is never lost. Run it with all writers
stopped and keep the backup table until the rollout is accepted:

```sql
START TRANSACTION;
INSERT IGNORE INTO service_client_scopes (service_client_id, scope)
SELECT service_client_id, 'backoffice.git.global-repository.read'
FROM service_client_scope_rename_<window> WHERE had_old = 1;
DELETE s
FROM service_client_scopes s
JOIN service_client_scope_rename_<window> b ON b.service_client_id = s.service_client_id
WHERE s.scope = 'backoffice.git.organization-repository.read' AND b.had_new = 0;
COMMIT;
```

The rename preserves `service_clients.id`, `client_id`, `secret_hash`, token
types and every unrelated scope. Do **not** use
`scripts/seed-service-client-v2.sh`: it recreates the client and rotates the
secret. Do not seed a new client as a substitute for the rename.

## Rollout

Deploy order and the wider initiative live in the platform runbook
`tpi-system-compose/docs/organization-git-rollout.md`.

1. Run the pre-deployment audit and record the grants and service clients.
2. Quiesce all Users replicas and client/pack administration.
3. Load the new catalogue in Users.
4. Deploy Users with V210; it performs the M2M rename before the service is
   ready.
5. Deploy Backoffice, then Prácticos, then the front.
