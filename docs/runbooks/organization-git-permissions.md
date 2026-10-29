# Organization Git permissions

Focal Users runbook for the Backoffice Git integration transition. It was
written during preparation; no migration, recipe, test or deployment was run by
the preparation.

## Scope

- Person permission `backoffice.git.write` keeps its code, becomes
  `scope: organization`, and moves from `PLATFORM_SUPER_ADMIN` to `ADMIN`.
  `ORG_ADMIN` gets the same pair explicitly.
- M2M scope `backoffice.git.global-repository.read` is renamed to
  `backoffice.git.organization-repository.read`, audience
  `backoffice-service`.
- `users.platform-settings.write` and the Users `git-link` endpoint policy are
  not changed.

## V210 migration

`src/main/resources/db/migration/V210__organization_git_permissions.sql` is a
forward-only, system-pack-only transition. It declares exactly three pairs:

| Pack | Kind | Change |
|---|---|---|
| `ADMIN` | `ORGANIZATION` | add `backoffice.git.write` |
| `ORG_ADMIN` | `ORGANIZATION` | add `backoffice.git.write` |
| `PLATFORM_SUPER_ADMIN` | `PLATFORM` | remove `backoffice.git.write` |

Before changing items it adds one version to `account_access_versions` for every
holder of an affected system pack. It touches only `permission_packs` with
`kind = 'SYSTEM'`, `organization_id IS NULL` and `deleted_at IS NULL`. It does
not touch `organization_pack_override_items`, custom packs or
`user_permission_grants`.

The startup seeder is additive and remembers first-seen pairs, so changing
`FactoryPack` alone cannot remove the platform pair. V210 performs that removal.
On an empty database the seeder creates the packs with the new catalogue
defaults: ADMIN and ORG_ADMIN hold the code, PLATFORM_SUPER_ADMIN does not.

Verify pack contents:

```sql
SELECT p.pack_key, p.holder_kind, i.permission_code
FROM permission_packs p
LEFT JOIN permission_pack_items i
  ON i.pack_id = p.id AND i.permission_code = 'backoffice.git.write'
WHERE p.kind = 'SYSTEM' AND p.organization_id IS NULL AND p.deleted_at IS NULL
ORDER BY p.pack_key;
```

Expected: a row with the code for `ADMIN` and `ORG_ADMIN`, and a row without it
for `PLATFORM_SUPER_ADMIN` and the other packs.

Verify versions for the holders of the changed packs:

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
by exactly one. Re-deploying the migration file does not run V210 again; Flyway
records it once.

## M2M scope grant recipe (owner-run, not executed)

The new catalogue stops issuing the old scope as soon as Users loads it. Existing
`service_client_scopes` rows keep the old text until an owner runs this
idempotent recipe:

```sql
INSERT IGNORE INTO service_client_scopes (service_client_id, scope)
SELECT service_client_id, 'backoffice.git.organization-repository.read'
FROM service_client_scopes
WHERE scope = 'backoffice.git.global-repository.read';

DELETE FROM service_client_scopes
WHERE scope = 'backoffice.git.global-repository.read';
```

It preserves `service_clients.id`, `client_id`, `secret_hash`, token types and
every unrelated scope. It is safe to run twice. The integration test
`OrganizationGitPermissionsIT` proves those properties on a disposable MySQL,
including a second client that never held the old scope and therefore gets no
new scope.

Do **not** use `scripts/seed-service-client-v2.sh` for this change: it deletes
and recreates the client and rotates the secret. Do not seed a new client as a
substitute for the rename.

## Direct grants and denials

- A direct ALLOW of `backoffice.git.write` on a platform account
  (`organization_id IS NULL`) remains in `user_permission_grants` but is inert:
  `EffectivePermissionService` keeps only codes the catalogue declares for the
  account kind. Do not delete arbitrary ALLOW or DENY rows as part of V210.
- A DENY of `backoffice.git.write` on an organization account was previously
  inert and is active after the scope change. It is respected: the account does
  not receive the code even though `ADMIN` holds it. Do not remove the denial.

`OrganizationGitPermissionsIT` asserts both cases, and that a direct platform
grant does not grant institutional access.

## Rollout and rollback

Deploy order and rollback live in the platform runbook
`tpi-system-compose/docs/organization-git-rollout.md`. The essential points:

1. Load the new catalogue in Users.
2. Deploy Users with V210.
3. Run the M2M recipe on every client that still holds the old scope.
4. Deploy Backoffice, then Prácticos, then the front.

A new backend with an old consumer is not a stable state. Back up the Identity
database and record the deployed image digests before the window. Rollback
restores the previous Users image and, when the new scope must disappear, runs
the inverse of the recipe scoped to the backed-up clients. Never edit or delete
an applied migration.
