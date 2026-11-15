# Data-subject rights (ARCO) in users-service: architecture

tpi-users is the **orchestrator** of the rights of access, rectification, erasure and objection of Law 25.326
(and restriction). This page describes the code that exists in the repository; the legal reasoning lives in
tpi-legal. It is not legal advice.

## Package boundaries

`ar.edu.utn.frc.tup.p4.usersservice.privacy` is a top-level package next to `auth`, `users` and `shared`.

| Rule | Enforced by |
|---|---|
| `privacy -> users, shared` is allowed | `ArchitectureTest` |
| `users -> privacy` and `auth -> privacy` are forbidden | `ArchitectureTest` |
| `privacy -> auth` only through `EphemeralTokenService` and `AuthPersonalDataPort` | `ArchitectureTest` |
| `privacy` never touches Redis or Kafka directly (events go through the outbox, leases through `shared/locks`) | `ArchitectureTest` |
| Privacy domain packages never depend on `privacy.controllers` | `ArchitectureTest` |

`PlatformAdminGuard` and `AdministratorGuard` stay what they are: locks for the "last admin" invariant. They
are **not** access guards and privacy code must not use them as such.

## What is implemented

| Piece | Where |
|---|---|
| Hash-chained, append-only records (actions, sensitive reads, per-request timeline) | `V223`, `privacy.audit`; see [AUDIT.md](AUDIT.md) |
| Encrypted justifications, data catalog, objectable functions, expected services | `V224` |
| Privacy profiles, platform floors, versioned retention templates, business calendar | `V225`; see [RETENTION.md](RETENTION.md) |
| Data requests, items, contacts, admin tasks, retired legajos (per organization), `users.anonymized_at` | `V226` |
| Personal-data inventory and its coverage test | `privacy.inventory`; see [DATA-INVENTORY.md](DATA-INVENTORY.md) |
| Deadline calculation and the request state machine | `privacy.calendar`, `privacy.requests` |
| Term validation against floors | `privacy.retention.RetentionFloorPolicy` |
| Door into the ephemeral auth stores | `auth.store.AuthPersonalDataPort` |
| Generic job lease | `shared.locks.JobLease` |
| Wire contract library | `privacy-starter/`, vendored in `.mvn/tpi-libs/` |
| Request lifecycle, resolver policy, guards, strong confirmation, notifications, tasks, deadline scanner | `privacy.requests`, `privacy.security`, `privacy.notifications`; see [HIERARCHY.md](HIERARCHY.md) and [NOTIFICATIONS.md](NOTIFICATIONS.md) |
| Retention templates (floors, second approver), calendar, privacy profile | `privacy.retention`, `privacy.calendar` |
| API: person, staff intake, organization admin, platform, public | `privacy.controllers`; contract pinned in [openapi-privacy.json](openapi-privacy.json) |

## Rule 6 of `AGENTS.md`

Marking a row with `deleted_at` is **not** erasing it. A logical delete is only an intermediate step with a
purge date; data with no reason to be kept (category A) is deleted physically at once; data that must be kept
(category C) is sealed and still ends. Erasure runs only through `privacy/` and is driven by the inventory.

## Request lifecycle

`RECEIVED -> IDENTITY_VERIFIED -> IN_REVIEW -> APPROVED -> IN_EXECUTION -> CONFIRMED_BY_ALL -> INFORMED`, with
`REJECTED`, `FAILED` and `CANCELLED` as exits. `DataRequestStateMachine` is the only place that knows the
transitions.

- `overdue` is a **flag**, not a state: an expired deadline never closes a request and never changes who
  resolves it (art. 14.2 and 16.3: expiry does not extinguish the duty to answer).
- Only the person desists. An admin rejects; nobody acts on their own request.
- Deadlines: `ACCESS` 10 calendar days (warning day 7); every other type 5 business days of the organization
  calendar (warning business day 3). The clock starts at the declared reception.

## Multi-organization

Every privacy row carries a `scope_key`: the organization id, or `PLATFORM` for platform accounts. Chains,
templates, calendar and profiles are per scope.

## Execution, holds and automations

| Piece | Where |
|---|---|
| Orchestrator: executions, per-service answers, closer, resend and timeout, re-issue after a hold | `privacy.execution` (`V237`) |
| Local erasure by category from the plan `privacy/users-erasure-plan.txt`, identity sealing, retired legajos | `privacy.execution.local` |
| Reveal of sealed identities | `privacy.execution.SealedIdentityService` |
| Holds and the hold requests of other services | `privacy.holds` (`V238`) |
| Objections and the AI transfer consent | `privacy.objections` |
| Access export (ZIP) and its object store port | `privacy.export`, `privacy.storage` (`V239`) |
| Rectification with encrypted items | `privacy.rectification` |
| Erasure ledger replica and rehydration | `privacy.ledger` (`V240`) |
| Sweep, restore, chain truncation, batches, inactivity, template rollouts | `privacy.automation` (`V241`-`V243`) |
| Evidence files of a request (upload, attach, download with an elevation, sweep) | `privacy.evidence` (`V245`) |
| Readers of `privacy.events` (the only classes that know spring-kafka) | `privacyevents` |
| Inventory and dry run of a request, executions with their manual steps (resend, justify, external recipients, official-channel delivery), expected services | `privacy.operations` (`V235`) |

Events and internal endpoints: [EVENTS.md](EVENTS.md). Expansion to other services:
[EXPANSION-GUIDE.md](EXPANSION-GUIDE.md). Matrix by legal provision: [COMPLIANCE-MATRIX.md](COMPLIANCE-MATRIX.md).
Restoring a backup: [../runbooks/privacy-restore.md](../runbooks/privacy-restore.md).

## Not implemented yet

Objections to functions that are not seeded and RESTRICTION requests cannot be executed (they can be filed and
resolved); the external-recipient task has no deadline of its own; batches and the sweep cover only organization
accounts and the platform tables respectively.

## API contract

`docs/privacy/openapi-privacy.json` is the slice of the OpenAPI document that covers the privacy paths and the
schemas they use. `PrivacyOpenApiExportIT` fails when it drifts from the running API; after an intended change run
`mvn -Dtest=PrivacyOpenApiExportIT -DargLine=-Dprivacy.openapi.update=true test` and commit the result. The front
builds against it.

## People search for the staff intake

`GET /api/users/staff/privacy/people?q=&page=&size=` (`privacy.people.PeopleSearchService`) lets whoever
holds `users.data-requests.intake` find the person a request received in writing is about. Only ACTIVE
(not deactivated, not anonymized) members of the caller's own organization are returned, found by part of
the first name, last name or e-mail, or by exact legajo (`q` has 2 to 60 characters, otherwise 400; 60
searches per caller per minute, otherwise 429). Each hit has only `user_id`, `display_name`, `masked_email`
(`j***@frc.utn.edu.ar`), `legajo` and `role`. Every search writes a `PEOPLE_SEARCH` entry in
`privacy_access_log` holding just the result count (`count=N`), never the text searched.
