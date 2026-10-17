# Users migration and shared-file ownership

## Flyway allocation

The Users Flyway baseline was checked before this change: 74 migration files,
unique Flyway versions, and `V105` as the highest version. The organization
model owns `V106` through `V110`; the permissions front starts at `V111`.
Keep versions unique across dotted and underscored Flyway version components
(for example, `V3_1` is version `3.1`).

| Versions | Owner | Scope |
|---|---|---|
| `V1`–`V105` | Users baseline owner (organization front) | Existing Users schema and history |
| `V106`–`V110` | Organization front | Organization table and seed, account and identity scoping, whitelist/invitation scoping, platform email exclusion, and supporting indexes |
| `V111`–`V149`, `V160` onward | Permissions front | Permission catalog assignments, packs, direct grants/denials, permission audit, and permission query support |
| `V150` | Organization events and support front (U3) | Temporary support grants |
| `V151` | Organization events and support front (U3) | Append-only support grant audit |
| `V152`–`V159` | Organization events and support front (U3) | Event outbox correlation metadata and reserved follow-up migrations |

Do not backfill an organization into existing rows. A `NULL organization_id`
identifies a platform account; the initial `tup` organization is seeded by
`V106`.

## Shared-file ownership

| Shared area or file | Organization front | Permissions front | Integration rule |
|---|---|---|---|
| Users migration baseline and `src/main/resources/db/migration/` | Owns the baseline, `V106`–`V110`, and `V150`–`V159` | Owns `V111`–`V149` and `V160+` | Keep the migration stream linear and version-unique; merge model migrations before permission migrations that reference the organization/user tables. |
| `users/entities/User.java` and user persistence | Owns `organization_id` and organization-scoped identity fields | Owns permission assignment relations only when introduced | Preserve the organization mapping and role label; make additive changes and coordinate overlapping edits. |
| `authz-starter/` | Owns the organization `ResourceOrgGuard` module | Owns permission checks, cache, and permission client | Keep the modules independently usable in the same artifact. |
| Gateway | Owns organization context, status checks, and public organization bootstrap routing | Defines the Users permissions endpoint contract and required service scope | Route and context changes stay with organization; permission policy and client stay with permissions. |
| Frontend `app.routes` and session | Owns organization routes/context/session first | Adds permission capabilities after that base lands | Organization changes merge first; permissions must preserve organization routing and session state. |
| `registry/services.yml` and permission catalog | No ownership | Owns catalog and permission declarations | Organization front does not edit the permission catalog. |
| Compose registration and organization seed/runbook | Owns organization service registration and organization seed/runbook | Owns permission catalog inputs needed by the permission service | The initial organization seed and initial permission assignments have separate owners; use the permissions front's assignment routine. |
