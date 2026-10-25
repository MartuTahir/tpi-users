# Permission catalogue: Users does not start without a valid one

The catalogue is the closed list of person permissions (`service.entity.action`). Compose renders it from the
`permissions` key of `registry/services.yml` into `registry/generated/permissions.json` and mounts it read-only into
this service at `/etc/tpi/permissions.json` (`USERS_PERMISSIONS_CATALOG_PATH`). It is separate from
`USERS_SCOPE_CATALOG`, which lists service scopes.

## What happens at startup

`PermissionCatalogConfig` reads the file once and `PermissionCatalog.parse` validates it:

- exactly the keys `revision` and `permissions`, and per permission `code`, `label`, `description`, `scope`, `service` plus the optional `reason`;
- `code` is three lowercase parts, no wildcard; `scope` is `organization` or `platform`; no duplicated code; a third action (anything but `read` or `write`) carries a non-empty `reason`, and a `reason` on a plain action is never blank;
- `revision` equals the SHA-256 Users recomputes from the content (the same canonical JSON compose hashes), so an edited
  or truncated file is rejected.

A configured path whose file is missing, unreadable or invalid **stops the application**. Users never becomes ready with
a catalogue it cannot trust, so Compose's readiness healthcheck never turns healthy. The error names the file and the
reason. An empty list is valid. With no path configured the catalogue is empty and a warning is logged (local runs and
tests); in Compose the path is always set.

The startup log carries the revision and the count, never the content: `permission catalogue loaded: revision=… permissions=N`.

## Changing it

A new, renamed or removed permission is a change in `registry/services.yml`, then `scripts/render-registry.sh`, then a
redeploy of `users-service` (`docker compose up -d users-service`). The file is not reloaded while running. Compare the
`revision` in the log with the one in `registry/generated/permissions.json` to confirm which catalogue is live;
`scripts/verify-onboarding.sh` in compose checks that the container sees the current file.

What happens to packs that reference a removed permission is part of the packs model (task P2), not of loading.

## Default packs and the base pack reconciliation

A catalogue entry may carry `default_packs`: the system packs a **new** code is seeded into (`STUDENT`, `PROFESSOR`,
`GESTOR`, `ADMIN` for organization codes, where `ADMIN` also covers `ORG_ADMIN`; `PLATFORM_SUPER_ADMIN` for platform
codes). The key is part of the revision. An older Users rejects it, so deploy this Users before a catalogue that
carries it.

At startup `FactoryPackSeeder` reconciles each system pack against its definition, the codes in `FactoryPack` plus the
catalogue codes that name it:

- a missing pack is created whole;
- a pack with no row in `permission_catalog_seen_codes` (its first reconciliation) is aligned to the definition once,
  as the factory alignment always did;
- otherwise each `(pack, code)` pair of the definition that is not in `permission_catalog_seen_codes` is added, audited
  in `permission_audit` as `base pack permission seeded` and announced as `PERMISSIONS_CHANGED`. Nothing is removed.

Every pair of the definition is then recorded as seen. A code a platform administrator removed from a base pack
(`DELETE /api/users/platform/base-packs/{key}/permissions/{code}`) is therefore never added back, and one they added is
kept. Holders of a changed pack get a new access version. Organization overrides keep their own sets. Removing or
renaming a code in a base pack still needs a migration: the reconciliation only adds.

## When it fails to start

| Message | Cause | Fix |
|---|---|---|
| `cannot read the permission catalogue at …` | The mount is missing or the path is wrong | Check the `users-service` volumes in compose and that `registry/generated/permissions.json` exists |
| `invalid permission catalogue at …: revision … does not match the content` | The file was edited by hand or cut short | Run `scripts/render-registry.sh` in compose and redeploy |
| `… invalid permission code …` / `has scope …` / `declared twice` | The renderer and this service disagree, or the file is not from the renderer | Regenerate; if the renderer produced it, fix whichever validation drifted |
