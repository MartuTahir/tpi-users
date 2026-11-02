# Versionable Terms and Conditions specification

**Component:** `users-service` (`users` module)
**Status:** implemented (backend)
**Scope:** versionable Terms and Conditions, the TERMS account gate, the
activation scheduler, and the public/persona/admin REST surface. The
frontend (`2026-PIV-TPI-FE`) is a separate, coordinated effort and out of
scope for this document.

This document records the design implemented by the
`feature/terms-of-service` branch (tasks B1-B6). It supersedes the earlier,
partial behavior where `users.legal.terms-version` was a fixed property read
only at registration and never checked again afterward.

## 1. Problem and objective

Before this feature, the service enforced acceptance of a single, hardcoded
Terms and Conditions version, and only at account creation. Nobody was ever
asked to re-accept a changed version, the two infrastructure admin accounts
(`AdminBootstrap`, `AdminRecoveryCommand`) were created without going through
any acceptance step at all, and there was no record of who accepted or
revoked what, or when.

The implemented model must let an ADMIN publish a new version with a
**grace period** before it becomes mandatory, keep a complete, queryable
**audit trail** of every acceptance and revocation, make the **initial
acceptance** of every account (including the two infrastructure admins)
unconditional, and keep the legal text and its short summary **multilingual**
end to end.

## 2. Decisions

- **DEC-T01 - Hybrid model with a configurable grace period.** A new version
  is, by default, only a notice. An optional `enforcementDate` is when it
  starts blocking non-acceptors; without one, it never blocks. The very first
  acceptance of an account (one that never accepted anything,
  `acceptedTermsVersion IS NULL`) is always blocking, with no grace period,
  regardless of `enforcementDate`.
- **DEC-T02 - One document, four sections.** `STUDENT`, `PROFESSOR`, `GESTOR`
  and `ADMIN` are sections of the same version, not four independent
  documents.
- **DEC-T03 - Rejecting means logging out, not a new account state.**
  `AccountStatus` is untouched. The next login re-enters the same gate.
- **DEC-T04 - `users-service` only.** No JWT claim, no gateway change.
- **DEC-T05 - Configurable cooldown.** The minimum number of days between two
  published versions lives in `legal_settings`, never hardcoded.
- **DEC-T06 - Real mailing is out of scope.** Only the domain event is
  published; wiring it into `tpi-notifications`' mail channel is a separate,
  deliberately postponed coordination (see DEC-T15).
- **DEC-T07 - Version management belongs to the platform.** The terms are
  platform-wide, so only a platform account holding `users.legal-terms.read` /
  `users.legal-terms.write` (the `PLATFORM_SUPER_ADMIN` pack) reaches the admin
  endpoints. No organization account does, its ADMIN included, and GESTOR has
  no access at all, not even read. The rule does not depend on `authz.mode`:
  every endpoint also checks the caller's effective permissions and organization
  (`PlatformPermissionCheck`), because the role fallback used while the mode is
  `off` or `shadow` cannot tell a platform ADMIN from an organization one.
- **DEC-T08 - The migration seeds the first version as ACTIVE, assigning no
  acceptance to anyone.** `AdminBootstrap` and `AdminRecoveryCommand` create
  their account with `acceptedTermsVersion = NULL`, with no exception for the
  first administrator of the system: it falls into the TERMS gate on its
  first login exactly like any other never-accepted account.
- **DEC-T09 - A short change summary is shown before the full text.** Most
  people accept without reading the whole document; a short, honest summary
  is better design than forcing a read nobody can verify happened.
- **DEC-T10 - Voluntary revocation.** Any user can withdraw their acceptance
  from their profile at any time, with no version pending. Revoking clears
  the acceptance, ends the session immediately, and leaves the account in
  the same loop as a forced rejection.
- **DEC-T11 - Transparency: current and upcoming version.** `GET /me`
  reports the live ACTIVE version and whether a newer one is already
  published or about to be enforced.
- **DEC-T12 - Configurability.** Every numeric/temporal parameter
  (`min_days_between_versions`, `fallback_locale`) lives in the single-row
  `legal_settings` table.
- **DEC-T13 - Complete audit trail.** `TermsAcceptance` is an append-only
  event log (`ACCEPTED` | `REVOKED`), never an overwritten "last acceptance"
  row. `TermsVersion` and `LegalSettings` follow the same `*_audit` pattern
  as `users`/`users_audit`.
- **DEC-T14 - Public, immutable history.** No version is ever physically
  deleted; a retired one moves to `RETIRED` and stays visible through
  `GET /legal/terms/history`. A `DRAFT` that never reached `SCHEDULED` is the
  only thing that can be withdrawn, and even then only *logically*
  (soft-deleted), for a reason specific to this repository: see §5.
- **DEC-T15 - Notification via the existing in-app channel, not a bespoke
  banner or mail.** Four domain events - `TermsVersionScheduled`,
  `TermsVersionScheduleCancelled`, `TermsVersionPublished` and
  `TermsVersionEnforcementReached` - are published to the outbox so that
  `tpi-notifications`' already-existing in-app channel can eventually
  consume them (see `docs/KAFKA-EVENT-CONTRACTS.md`).
  `TermsVersionScheduled` (DEC-T22) is the advance notice, fired when the
  admin schedules the version, ahead of the other two; without it the first
  active notice a user gets lands the same day the version is already
  `ACTIVE` (or even already enforced, with no grace period).
  `TermsVersionScheduleCancelled` (DEC-T23) undoes it if the admin cancels
  before `effectiveFrom`. Registering the trigger on the notifications side
  is explicitly out of scope here, same as DEC-T06. Until that integration
  exists, the frontend keeps an interim banner of its own.
- **DEC-T16 - Multilingual end to end.** Both the UI copy (frontend-only) and
  the legal content itself (`terms_version_sections`, `terms_version_summaries`)
  are multilingual. The admin fills in content per locale; the fallback
  locale (`legal_settings.fallback_locale`, default `es`) is mandatory, every
  other locale is optional, and the server resolves content with fallback
  before it ever reaches the frontend.
- **DEC-T17 - A pre-acceptance's lifecycle is tied to its version, not just to
  promotion.** Promoting a pre-acceptance into a real acceptance (B3) logs its
  own `ACCEPTED` event with `occurredAt` = the activation instant: the one
  logged at pre-accept time only ever covered the pre-acceptance itself.
  `cancelSchedule` and `deleteDraft` clear `preAcceptedTermsVersion` for every
  account pointing at that version's code, so a cancelled or withdrawn
  version never leaves a dangling pre-acceptance behind. Revoking a real
  acceptance (DEC-T10) also clears any pending pre-acceptance in the same
  write, logging its own `REVOKED` event: otherwise a later promotion would
  silently undo the explicit revocation. `withdrawPreAcceptance` only logs a
  `REVOKED` event when the version it withdraws is still `SCHEDULED` - one
  already cancelled or deleted never became an acceptance to begin with.
- **DEC-T18 - `versionCode` must be `vX.Y.Z` for anything created from here
  on.** `CreateTermsVersionRequest` enforces the pattern at the boundary.
  `SemanticVersion.isHigher` still fails open (never blocks) when either side
  does not parse - defense-in-depth for a code that pre-dates this
  validation, not a second format validator - and never throws, including on
  a syntactically matching code whose digits overflow `int`. The `FULL`
  pattern (`vX.Y.Z`) is case-insensitive, same as the legacy bare `vN` one,
  so `V1.2.3` parses like `v1.2.3`.
- **DEC-T19 - `TermsVersionPublished.requiresApproval` is additive, not a
  schema bump.** It stays on `event_version 1`: any outbox row written before
  this field existed, still pending delivery at deploy time, simply lacks it.
  The Java payload type is `Boolean`, not a primitive, so this service's own
  model never conflates "absent" with "false"; see
  `docs/KAFKA-EVENT-CONTRACTS.md` for what that means for a consumer.
- **DEC-T20 - The TERMS gate's extra query stays, for now.** It runs on every
  authenticated request against users-service, reading the one `ACTIVE` row -
  which changes rarely. A short-TTL cache invalidated on activation would
  remove it, but is deferred rather than added under this PR; the cost is
  bounded and known (`AccountGateInterceptor.isTermsPending`).
- **DEC-T21 - Pre-acceptance promotion (B3) stays per-entity, not a bulk
  `UPDATE`.** `users_audit` is populated by `AuditHibernateListener`, a
  Hibernate entity-level listener that a bulk JPQL/native `UPDATE` never
  triggers; switching would silently stop auditing every promotion. Accepted
  as-is given this project's real cohort size, revisited only if that
  assumption stops holding.
- **DEC-T22 - `TermsVersionScheduled` is published from `TermsVersionService
  .schedule()`, not from the activation job.** The other two DEC-T15 events
  are emitted by `TermsVersionActivationJob` because they both fire when a
  scheduled clock condition becomes true (`effectiveFrom` reached,
  `enforcementDate` reached), something only a poll can detect. Scheduling
  itself is a synchronous admin action with no clock condition to poll for,
  so its event is published directly inside the same transaction as the
  `DRAFT -> SCHEDULED` write - same pattern, different trigger. Every DEC-T15
  event, from the service and from the job alike, goes through the one
  `TermsVersionEventPublisher` collaborator (bundling `AccountEventPublisher`
  + `KafkaTopicsProperties`): it keeps both callers under checkstyle's
  constructor-parameter cap and gives the next event an obvious home.
- **DEC-T23 - `cancelSchedule` also publishes an event.** A
  `TermsVersionScheduled` notice (DEC-T22) may already be out by the time an
  admin cancels the schedule; without a matching
  `TermsVersionScheduleCancelled`, a user could see an advance notice for a
  version that never actually arrives, with nothing ever telling them it
  won't. The payload is deliberately minimal (`versionCode` only) - this
  event's only job is to let a consumer find and retire whatever it already
  sent for that code, not to describe the version itself.
- **DEC-T24 - The cancellation notice goes only to the accounts that were told
  about the launch, tracked per account.** When an admin cancels a SCHEDULED
  version, `GET /me` carries `cancelled_terms_version` for the accounts that
  had either dismissed its advance notice (`terms_last_seen_version`) or
  pre-accepted it (`pre_accepted_terms_version`); anyone else never heard of
  the launch, so a notice about it would only confuse. Who was told is not
  recorded anywhere else, so `cancelSchedule` flags those accounts
  (`users.cancelled_terms_notice_version`) in the same transaction, *before*
  it clears the dangling pre-acceptances (DEC-T17) - they are part of the
  audience. `POST /me/terms/dismiss-cancelled-notice` clears the flag only if
  the code matches the pending one, so a stale acknowledgement cannot swallow
  a newer cancellation and a client cannot pre-dismiss a future one. A pending
  flag is also dropped when the same version is scheduled again (`schedule()`),
  since "it was cancelled" stopped being true. Keying on a per-account pending
  marker, rather than on the last code a user dismissed, is what keeps a reused
  `version_code` (DEC-T14 lets a withdrawn draft's code be created again) from
  being suppressed by an older dismissal; it also makes `/me` read one column
  instead of querying `terms_versions`. Per-entity saves, not a bulk `UPDATE`,
  for the audit reason in DEC-T21. `terms_versions.cancelled_at` records the
  last cancellation and is cleared when the version is scheduled again.
- **DEC-T25 - `GET /me` reports the terms news, and what it is about.**
  `newer_terms_available` is the union of three independent notices: a newer
  ACTIVE version the account neither accepted nor dismissed, an announced
  SCHEDULED version it neither accepted, pre-accepted nor dismissed, and a
  cancelled launch it has not acknowledged (DEC-T24). All three are off while
  re-acceptance is required, because the gate takes over then. A flag alone
  cannot tell a client *which* news it is, so `/me` also carries
  `scheduled_terms_version` (the announced code, or null),
  `scheduled_terms_revision` (the schedule row's `updated_at`, which moves on
  every schedule, so cancelling, editing and scheduling the same code again is
  noticed even by an account that dismissed nothing) and
  `terms_last_seen_version`. This supersedes DEC-T24's remark that `/me` never
  queries `terms_versions`: it now reads the ACTIVE and the SCHEDULED rows on
  every call. If that cost ever shows up, the SCHEDULED row is the one to cache:
  it only changes when an admin schedules or cancels, so the cache must be
  invalidated there and by the activation job.
  `schedule()` forgets `terms_last_seen_version` for the accounts that had
  dismissed *that same code* (and only that code), so a relaunch is news again;
  `cancelSchedule` keeps it on purpose, because it is how DEC-T24 knows whom
  to tell.
  **Known limitation:** `terms_last_seen_version` is a single slot shared by
  the ACTIVE and the SCHEDULED notices. An account that has not accepted a
  non-blocking ACTIVE version *and* has a SCHEDULED one pending can only keep
  one of them dismissed: dismissing the second brings the first back, and the
  flag stays up until it accepts the ACTIVE version or pre-accepts the
  SCHEDULED one. It needs an ACTIVE version without `enforcementDate` that the
  account never accepted, so it is rare. Tracking the dismissals as a set of
  codes would remove it; accepting non-blocking versions on the account's
  behalf was considered and discarded, because a consent the user never gave is
  a legal decision, not a technical one.

- **DEC-T26 - A draft gets its version code when it is scheduled.** Giving
  the code at creation let drafts reserve numbers between them and leave gaps in
  the sequence. `terms_versions.version_code` is nullable (V125) and
  `POST /admin/legal/terms-versions/{id}/schedule` takes the code
  (`version_code`). The code must be `vX.Y.Z` with X and Y a single digit and
  Z up to two, unused, higher than every version that went out
  (ACTIVE, SCHEDULED or RETIRED, else 409 `terms-version-code-regressive`) and
  at most one major ahead of it. Creating a draft with a code is still accepted
  (the older clients did), and a draft that has one can be scheduled without
  sending it. **Cancelling a launch gives the code back:** `cancelSchedule`
  clears it, so another draft (or the same one) can take it, and V126 released
  the codes the drafts of that time still held. The notices, the dangling
  pre-acceptances and the cancellation event keep naming the launch by the code
  it went out with.
- **DEC-T27 - A cancelled launch voids the early acceptances, and says so.**
  Clearing a pre-acceptance (DEC-T17) used to leave no trace, so an account that
  accepted the version again later looked like it had accepted it twice. It now
  writes a `CANCELLED` event in the account's own log (V127), shown in the
  profile history.
- **DEC-T28 - The terms audit log.** `terms_audit_log` (V127) is an
  append-only record of what admins do with versions (draft created, edited,
  deleted, scheduled, schedule cancelled) and the platform does (activated,
  retired), and of what people do with their acceptance (accepted, accepted
  early, revoked, early acceptance withdrawn or voided, rejected at the gate).
  Editing a draft is only recorded when its content really changed. It is
  written through `TermsAuditRecorder` (admin actions) and
  `TermsAcceptanceRecorder` (acceptances, which also feeds the person's own
  log), in the transaction of what it records. It cannot be changed from
  anywhere: its repository only offers `save`, the only endpoint is a `GET`, and
  there is no update or delete path. Admins read it with
  `GET /admin/legal/terms-audit`, filtered by `action` (comma separated),
  `version`, `user` (name or email of the actor or the person concerned),
  `from`/`to` and paged (10 by default, at most 50). V128 backfilled the
  acceptances and revocations that existed (`details = 'backfill'`); what
  admins did with versions before the audit was never recorded anywhere.
  *Rejecting* the terms is ending the session on the client (DEC-T03), so
  `POST /me/terms/reject` exists only to leave the trace; it is exempt from the
  gates like the other exits.

## 3. Data model

| Table | Purpose |
|---|---|
| `terms_versions` | One row per version. `status`: `DRAFT` → `SCHEDULED` → `ACTIVE` → `RETIRED`. `effective_from`, `enforcement_date` (nullable), `retired_at`, `enforcement_notified_at`. Generated columns enforce, at the database level, that at most one row is `ACTIVE` and at most one is `SCHEDULED` at a time. |
| `terms_versions_audit` | Standard `*_audit` mirror, written automatically by `AuditHibernateListener` on every update. |
| `terms_version_sections` | One row per `(terms_version_id, role, locale)`: the legal text itself. |
| `terms_version_summaries` | One row per `(terms_version_id, locale)`: the short change summary (DEC-T09). |
| `terms_acceptances` | Append-only `ACCEPTED`/`REVOKED`/`CANCELLED` event log (the person's own), one row per user action (DEC-T27). |
| `terms_audit_log` | Append-only audit that admins read: what was done with versions and with acceptances, by whom (DEC-T28). |
| `legal_settings` | Single configurable row (`min_days_between_versions`, `fallback_locale`). |
| `legal_settings_audit` | Standard `*_audit` mirror. |
| `users.terms_version_accepted` / `terms_accepted_at` | The account's current acceptance, unchanged columns from before this feature (widened to `VARCHAR(50)` in V117 to match `version_code`). |
| `users.terms_last_seen_version` | New: the newest version the account was shown a non-blocking notice for (DEC-T15's "entendido"), so the fallback banner does not reappear once dismissed. |
| `users.cancelled_terms_notice_version` | The version whose cancelled launch this account still has to be told about (DEC-T24); set at cancel time, cleared on acknowledgement. |

A `DRAFT` that is withdrawn (B2's "delete a draft") is **soft-deleted**, not
physically removed. `TermsVersion` uses `@AuditedTable`, and the shared
`AuditHibernateListener` unconditionally rejects a physical `DELETE` of any
audited entity; a logical delete goes through the normal audited-update path
instead, which also means it is automatically recorded in
`terms_versions_audit` like any other change.

## 4. The TERMS gate

`AccountGateInterceptor` gained a fourth gate (`SkipAccountGate.Gate.TERMS`),
alongside `ACCOUNT_STATUS`, `PASSWORD` and `ONBOARDING`. A request is
blocked when:

- `acceptedTermsVersion IS NULL` (always, no grace period), or
- the ACTIVE version has a non-null `enforcementDate`, `now >= enforcementDate`,
  **and** the account's accepted version does not match the ACTIVE version's
  code.

The gate compares against the real clock on every request; no scheduled job
is involved in the blocking decision itself (see §5), so a session that is
already open starts failing on its very next request the moment the
enforcement date is crossed, with no re-login required.

`GET /me` and the four `/me/terms/*` endpoints (`accept`, `dismiss-notice`,
`revoke`, `history`) are exempt from all four gates at once, not just TERMS:
non-negotiable #4 of `AGENTS.md` requires a gate's exit point to be exempt
from every gate, because the account that most needs it (a freshly
bootstrapped admin) can have more than one gate pending simultaneously.

## 5. Activation and notification

`TermsVersionActivationJob` runs a simple, stateless poll
(`users.terms.activation-polling-delay`, default `PT1M`):

1. Promotes the due `SCHEDULED` version to `ACTIVE`, retiring whatever was
   `ACTIVE` before it, and publishes `TermsVersionPublished`.
2. Checks whether the `ACTIVE` version's `enforcementDate` was just crossed
   and, if so and not already notified, publishes
   `TermsVersionEnforcementReached` and stamps `enforcement_notified_at` so
   it fires exactly once.

The job is naturally tolerant of downtime: a missed tick is simply caught by
the next one, since it only ever asks "is anything due right now", never
"what did I miss". The job is disabled in the test profile
(`users.terms.activation-job-enabled=false`); integration tests drive a
locally constructed job instance with their own `Clock` instead.

## 6. API surface

See the plan's §6 for the full contract. In short:

- **Public** (`${app.api.public-path}/legal/terms*`): current version,
  one specific version, and the retired-versions history - all resolved to a
  requested `locale` with server-side fallback (DEC-T16).
- **Persona** (`${app.api.private-path}/me/terms/*`): `accept`,
  `dismiss-notice`, `revoke`, `reject` (DEC-T28), and the caller's own paginated history.
  `GET /me` carries the notice state (DEC-T25): `newer_terms_available`,
  `scheduled_terms_version`, `scheduled_terms_revision`,
  `terms_last_seen_version`, `pre_accepted_terms_version` and
  `cancelled_terms_version`.
- **Admin** (`${app.api.private-path}/admin/legal/*`): the full version
  lifecycle (create/edit/schedule/cancel/delete a draft; the code is given when
  scheduling, DEC-T26), the read-only audit (`GET /terms-audit`, DEC-T28) and
  the cooldown/fallback-locale settings.

## 7. Testing

`TermsOfServiceIT` (B6) exercises every row of the plan's scenario matrix
end to end against a real MySQL. It is the one class in the suite allowed to
mutate the global ACTIVE/SCHEDULED state; every other integration test that
submits a terms version reads the live one dynamically from
`TermsVersionRepository` instead of a hardcoded string, so that activating a
new version in `TermsOfServiceIT` never breaks an unrelated test elsewhere
in the shared-JVM database.
