# Users migration and shared-file ownership

## Flyway allocation

A fresh `origin/develop` contains migrations through `V128`. Open PR #186
reserves `V150` through `V158`; the integrated organization and permission
migrations now start at `V159`. PR #120's login-history family backfill is
`V181`. The Course and Sandbox pack additions use `V182`. These allocations
avoid collisions while preserving the dependency order between organization
setup and permission migrations.

Keep versions unique across dotted and underscored Flyway version components
(for example, `V3_1` is version `3.1`). Recheck `origin/develop` and open PRs
before allocating each new version.

| Versions | Owner | Scope |
|---|---|---|
| `V1`–`V128` | Existing Users baseline and `origin/develop` | Existing Users schema and history; current upstream migrations include emergency recovery, trusted devices, legal settings, terms lifecycle and audit, platform settings, and outbox maintenance |
| `V150`–`V158` | Open PR #186 (not merged into this worktree) | Organization and permission integration migrations |
| `V159`–`V163` | Local organization integration | Organization table and seed, account and identity scoping, whitelist and invitation scoping, platform email exclusion, and supporting indexes |
| `V164`–`V166` | Local permissions integration | Permission packs, direct grants and denials, and permission audit |
| `V167`–`V171` | Local organization events and support integration | Temporary support grants, append-only grant audit, outbox correlation metadata, platform organization provisioning, and audited support-grant permission checks |
| `V172`–`V175` | Local organization and permissions integration | Organization email domains and audit, branding, platform permission packs, and role defaults |
| `V176` | Permissions front | Rename the Backoffice person permission and preserve existing pack and grant assignments |
| `V177`–`V179` | Local integration | Platform notification packs, organization admin configuration permissions, and factory-pack matrix alignment |
| `V180` | Permissions front | Rename the LLM calibration person permission and preserve existing pack and grant assignments |
| `V181` | PR #120 integration | Add parsed browser and operating-system families and backfill login history for new-device detection |
| `V182` | Permissions front | Add Course attendance and Sandbox permissions to the factory packs |
| `V223`–`V226` | Privacy (ARCO) | Hash-chained audit tables with triggers (V223), data catalog and expected services (V224), privacy profiles, retention floors and templates, business calendar (V225), data requests, tasks, retired legajos and the anonymization columns (V226) |
| `V235` | develop (gestor theoretical question bank) | Gestor permissions; privacy migrations after V226 start at V236 |
| `V236` | Privacy (ARCO) | Held events and privacy elevations (V236) |
| `V237` | Privacy (ARCO) | Erasure orchestration: executions and per-service responses, sealed identities, hash-chained erasure ledger, retention holds and acks, objections, AI transfer consents, `purge_after` on login history and profile audit |
| `V238` | Privacy (ARCO) | Retention hold requests raised by other services |
| `V239` | Privacy (ARCO) | Access export: uploaded parts and the ZIPs (kept 7 days) |
| `V240` | Privacy (ARCO) | Replication state of the erasure ledger to its bucket |
| `V241` | Privacy (ARCO) | Restores from backup (who re-applied the ledger, when, how many) |
| `V242` | Privacy (ARCO) | Erasure batches with members and approvals; inactivity warnings |
| `V243` | Privacy (ARCO) | Retention template rollouts per service |
| `V244` | Privacy (ARCO) | Flows and response timeout of the expected services; justifications of service answers; follow-up steps of a request |
| `V245` | Privacy (ARCO) | Evidence files of data-rights requests |
| `V246` onward | Available | Check `origin/develop` and open PRs before allocating a version |

Do not backfill an organization into existing rows. A `NULL organization_id`
identifies a platform account; the initial `tup` organization is seeded by
`V159`.

The local development database may have recorded the earlier local migration
numbers. Do not reuse that database against the renumbered integration stream
without restoring or rebuilding it from a compatible baseline; this integration
worktree does not alter the shared stack.

## Shared-file ownership

| Shared area or file | Organization front | Permissions front | Integration rule |
|---|---|---|---|
| Users migration baseline and `src/main/resources/db/migration/` | Owns `V159`–`V163` and `V167`–`V175` | Owns `V164`–`V166`, `V176`–`V180`, and `V182` | `origin/develop` owns `V1`–`V128`; keep the migration stream linear and version-unique. PR #120 owns the compatible `V181` login-history backfill. |
| `users/entities/User.java` and user persistence | Owns `organization_id` and organization-scoped identity fields | Owns permission assignment relations only when introduced | Preserve the organization mapping and role label; make additive changes and coordinate overlapping edits. |
| `authz-starter/` | Owns the organization `ResourceOrgGuard` module | Owns permission checks, cache, and permission client | Keep the modules independently usable in the same artifact. |
| Gateway | Owns organization context, status checks, and public organization bootstrap routing | Defines the Users permissions endpoint contract and required service scope | Route and context changes stay with organization; permission policy and client stay with permissions. |
| Frontend `app.routes` and session | Owns organization routes/context/session first | Adds permission capabilities after that base lands | Organization changes merge first; permissions must preserve organization routing and session state. |
| `registry/services.yml` and permission catalog | No ownership | Owns catalog and permission declarations | Organization front does not edit the permission catalog. |
| Compose registration and organization seed/runbook | Owns organization service registration and organization seed/runbook | Owns permission catalog inputs needed by the permission service | The initial organization seed and initial permission assignments have separate owners; use the permissions front's assignment routine. |
