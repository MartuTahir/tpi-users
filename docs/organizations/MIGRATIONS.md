# Users migration and shared-file ownership

## Flyway allocation

The integrated Users stream contains the untouched `origin/develop` migrations
through `V124`, followed by the organization and permission migrations at
`V125` through `V141`. Their contents are unchanged from the integration
branch; only their Flyway versions moved to follow develop. The versions are
unique. Keep versions unique across dotted and underscored Flyway version
components (for example, `V3_1` is version `3.1`).

| Versions | Owner | Scope |
|---|---|---|
| `V1`–`V105` | Existing Users baseline | Existing Users schema and history |
| `V106`–`V124` | `origin/develop` | Emergency recovery, trusted devices, legal settings and terms lifecycle, platform settings, outbox index, and reconciliation state |
| `V125`–`V129` | Organization front | Organization table and seed, account and identity scoping, whitelist/invitation scoping, platform email exclusion, and supporting indexes |
| `V130`–`V132` | Permissions front | Permission packs, direct grants/denials, and permission audit |
| `V133`–`V137` | Organization events and support front | Temporary support grants, append-only grant audit, outbox correlation metadata, platform organization provisioning, and audited support-grant permission checks |
| `V138`–`V141` | Organization and permissions fronts | Organization email domains and audit, branding, platform permission packs and role defaults |
| `V142` onward | Available | Future migrations; check `origin/develop` before allocating a version |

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
