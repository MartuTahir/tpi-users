# Users migration and shared-file ownership

## Flyway allocation

The local integration worktree carries the organization and permission
migrations at `V125` through `V141`. A fresh `origin/develop` now contains
terms migrations through `V128`, and open PR #186 reserves `V150` through
`V158` for its integration. This task uses `V159` for the Backoffice person
permission rename. The older local `V125` through `V128` filenames still need
reconciliation against the fresh develop history before the integration branch
is merged; do not renumber them independently.

Keep versions unique across dotted and underscored Flyway version components
(for example, `V3_1` is version `3.1`). Recheck `origin/develop` and open PRs
before allocating each new version.

| Versions | Owner | Scope |
|---|---|---|
| `V1`–`V105` | Existing Users baseline | Existing Users schema and history |
| `V106`–`V128` | `origin/develop` (fresh fetch, 2026-10-22) | Emergency recovery, trusted devices, legal settings and terms lifecycle, platform settings, outbox index, reconciliation state, and terms audit |
| `V125`–`V129` | Local organization integration (V125–V128 collide with fresh upstream names) | Organization table and seed, account and identity scoping, whitelist/invitation scoping, platform email exclusion, and supporting indexes |
| `V130`–`V132` | Local permissions integration | Permission packs, direct grants/denials, and permission audit |
| `V133`–`V137` | Local organization events and support integration | Temporary support grants, append-only grant audit, outbox correlation metadata, platform organization provisioning, and audited support-grant permission checks |
| `V138`–`V141` | Local organization and permissions integration | Organization email domains and audit, branding, platform permission packs and role defaults |
| `V150`–`V158` | Open PR #186 | Organization and permission integration migrations |
| `V159` | Permissions front | Rename the Backoffice person permission and preserve existing pack and grant assignments |
| `V160`–`V162` | Local integration | Platform notification packs, organization admin configuration permissions, and factory-pack matrix alignment |
| `V163` | Permissions front | Rename the LLM calibration person permission and preserve existing pack and grant assignments |
| `V164` onward | Available | Future migrations; check `origin/develop` and open PRs before allocating a version |

Do not backfill an organization into existing rows. A `NULL organization_id`
identifies a platform account; the initial `tup` organization is seeded by
`V125`.

## Shared-file ownership

| Shared area or file | Organization front | Permissions front | Integration rule |
|---|---|---|---|
| Users migration baseline and `src/main/resources/db/migration/` | Owns `V125`–`V129` and `V133`–`V141` | Owns `V130`–`V132` | `origin/develop` owns the unchanged `V1`–`V124` history; keep the migration stream linear and version-unique. |
| `users/entities/User.java` and user persistence | Owns `organization_id` and organization-scoped identity fields | Owns permission assignment relations only when introduced | Preserve the organization mapping and role label; make additive changes and coordinate overlapping edits. |
| `authz-starter/` | Owns the organization `ResourceOrgGuard` module | Owns permission checks, cache, and permission client | Keep the modules independently usable in the same artifact. |
| Gateway | Owns organization context, status checks, and public organization bootstrap routing | Defines the Users permissions endpoint contract and required service scope | Route and context changes stay with organization; permission policy and client stay with permissions. |
| Frontend `app.routes` and session | Owns organization routes/context/session first | Adds permission capabilities after that base lands | Organization changes merge first; permissions must preserve organization routing and session state. |
| `registry/services.yml` and permission catalog | No ownership | Owns catalog and permission declarations | Organization front does not edit the permission catalog. |
| Compose registration and organization seed/runbook | Owns organization service registration and organization seed/runbook | Owns permission catalog inputs needed by the permission service | The initial organization seed and initial permission assignments have separate owners; use the permissions front's assignment routine. |
