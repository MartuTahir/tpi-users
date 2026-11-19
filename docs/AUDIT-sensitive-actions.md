# Audit of sensitive actions

Which sensitive actions of `users-service` leave a trace, where the trace is kept, and who can
read it. It is the inventory behind Taiga task #9383 (story #9246, "Auditoría e historial
completos de las acciones"), kept in step with the code.

## Where the trace is kept

| Mechanism | What it keeps | Can an ADMIN read it from this service? |
|---|---|---|
| **History tables** (`*_audit`, written by `AuditHibernateListener`) | A copy of the row **before** each update; the logical deletion is an update too. Inserts leave no copy: the row itself says who created it. | Yes, through `GET /api/users/admin/audit`, for the eight kinds listed below. |
| **Audit events** (outbox → `identity.audit.events`) | An event with the actor and the facts, never a secret. | No. They go out through Kafka; see `KAFKA-EVENT-CONTRACTS.md`. |
| **Business events** (outbox → `users.events`) | Events for the services that react to them, not meant as audit. | No. |
| **`terms_audit_log`** | What admins did with terms versions and what people did with their acceptance. | Yes, through `GET /api/users/admin/legal/terms-audit`. |
| **`login_history`** | Successful logins. | Yes, through the access-history endpoints. |

## `GET /api/users/admin/audit`

ADMIN only. One log merged from the history tables and the audited tables themselves, newest
first. Each audited row contributes the states it had before each of its updates and, as its
newest entry, the state it has now (`current: true`, `version: null`).

- `actor_user` / `actor_service` / `trace_id` / `changed_at` say **who wrote that state and when**.
  So the change from one state to the next is attributed by the entry of the **newer** state.
- `changed_fields` lists the snapshot columns whose value differs from the previous state of the
  same row, and is `null` for the first state of a row.
- `action` names what the entry did. It is not stored: the service works it out by comparing the
  state with the one the same row had before (`AuditLogSql`), so every client names an entry the
  same way. First rule that matches:

  | `action` | When |
  |---|---|
  | `CREATED` | The first state of the row (`changed_fields` is `null`). |
  | `REMOVED` / `RESTORED` | `deleted_at` changed: set, or cleared. |
  | `ROLE_CHANGED` | `role` of a `USER` changed. |
  | `STATUS_CHANGED` | The state changed: `account_status` of a `USER`, `state` of a `STAFF_INVITATION`, `status` of a `WHITELIST_REQUEST`. |
  | `UNCHANGED` | A write that changed none of the columns the log shows. |
  | `UPDATED` | Anything else. |
- A row that was never updated has a single entry: its current state, with its creator.
- A logically deleted row is included: its current entry carries `deleted_at` and who deleted it.
- Two changes inside one transaction are archived once, so they read as one.
- Kinds (`entity` filter): `USER`, `WHITELIST_ENTRY`, `WHITELIST_REQUEST`, `SERVICE_CLIENT`,
  `GIT_PROVIDER_LINK`, `PLATFORM_SETTINGS`, `LEGAL_SETTINGS`, `STAFF_INVITATION`.
- `sort=<field>,<asc|desc>` orders **every** matching entry before the page is cut, so it combines
  with the filters and with paging. Without it, or with an empty one, the log is `changed_at,desc`
  (an empty `entity` means every kind, in the same way). The direction may be left out (`asc`) and
  neither part minds the case. An unknown field or direction, or a `sort` given twice, is a 400,
  never ignored.

  | Field | Orders by |
  |---|---|
  | `changed_at` | The instant the state was written. |
  | `actor` | The names of the person who wrote the state, else the service name. Never the id. |
  | `action` | The name in the `action` field (`CREATED` … `UPDATED`). |
  | `entity` | The kind, by its name (`GIT_PROVIDER_LINK` … `WHITELIST_REQUEST`). |
  | `subject` | The record by its readable field: the names of an account (else its email), the email of a whitelist entry or a staff invitation, the requested email of a request, the client id of a service client, the user name of a Git link. |

  Entries without a value (no actor, the single settings rows as a subject) go last in either
  direction. Equal values keep the newest first and then the row id, so an entry does not change
  page between two requests. Names are compared with the collation of the database
  (`utf8mb4_0900_ai_ci`: no case, no accents). The limit `(page + 1) * size <= 10000` applies to
  every order.
- Snapshots show only the columns of `AuditSnapshots`, once for history rows and once for current
  rows (a test pins that both lists match). They never show a password hash, a TOTP secret, a
  service-client secret or an invitation token hash.

## Inventory

"Readable" means an ADMIN can find it in this service. Events without it are Kafka-only until a
queryable store for them exists.

### Accounts and roles

| Action | Where it starts | What is recorded | Readable | Tests |
|---|---|---|---|---|
| Role change | `PATCH /api/users/{id}/role` | `USER` entries with `changed_fields: ["role"]`; `ROLE_CHANGED` with the operator | Yes | `AdminRulesIT`, `AuditControllerIT` |
| Account deactivation | `DELETE /api/users/{id}` | `USER` current entry with `deleted_at` and the actor; `ACCOUNT_DEACTIVATED` on `users.events` | Yes | `AdminRulesIT`, `AuditControllerIT` |
| Account created by an ADMIN | `POST /api/users` | `USER` entry with the creator; `ACCOUNT_CREATED_BY_ADMIN` | Yes | `AdminRulesIT` |
| First ADMIN (bootstrap) | CLI `AdminBootstrap` | `ADMIN_BOOTSTRAP_CREATED` | No | `AdminBootstrapIT` |
| Break-glass recovery | CLI `AdminRecoveryCommand` | `ADMIN_BREAKGLASS_RECOVERY` | No | `AdminRecoveryKafkaIT` |
| Emergency ADMIN recovery (web) | `AdminEmergencyRecoveryService` | Mandatory events written with the operation | No | `AdminEmergencyRecoveryIT` |

### Whitelist and invitations

| Action | Where it starts | What is recorded | Readable | Tests |
|---|---|---|---|---|
| Whitelist entry added / removed | `POST`, `DELETE /api/users/whitelist` | `WHITELIST_ENTRY` entries; `WHITELIST_ENTRY_ADDED` / `_REMOVED` | Yes | `WhitelistServiceIT` |
| Whitelist request created | `POST /api/users/whitelist/requests` | `WHITELIST_REQUEST` current entry with the requester | Yes | `AuditControllerIT` |
| Whitelist request resolved | `PATCH /api/users/whitelist/requests/{id}` | `WHITELIST_REQUEST` entries; `WHITELIST_REQUEST_RESOLVED` | Yes | `WhitelistServiceIT` |
| Request expired by the job | `WhitelistRequestExpirationJob` | The same, with the system as actor | Yes | `WhitelistRequestExpirationIT` |
| Staff invitation revoked / re-sent | `/api/users/staff-invitations/{id}` | `STAFF_INVITATION` entries (`state`, `generation`, `revoked_at` change) | Yes | `AuditControllerIT` |
| Cohort invitations revoked | `DELETE /api/users/invitations` | `INVITATION_TOKEN_REVOKED` | No | `InvitationRevocationIT` |
| Invitation redeemed | `POST /api/users/public/invitations/redeem` | `INVITATION_SESSION_ISSUED` | No | `InvitationRedeemIT` |

### Credentials, sessions and access

| Action | Where it starts | What is recorded | Readable | Tests |
|---|---|---|---|---|
| Password change or reset | `/auth/password/change`, `/password/reset/confirm` | `PASSWORD_CHANGED` on `users.events` **and** on `identity.audit.events`; `password_changed_at` in the `USER` snapshot | Partly | `PasswordResetIT`, `AuditControllerIT` |
| TOTP turned on, off, recovery codes replaced | `/me/totp/*` | `TOTP_ENABLED`, `TOTP_DISABLED`, `TOTP_RECOVERY_CODES_REGENERATED`; never a secret or a code | No | `LoginTotpIT`, `TotpServiceThrottleTest` |
| Remote session close | `DELETE /auth/sessions*` | `SESSIONS_REMOTELY_CLOSED` | No | `SessionManagementIT` |
| Trusted devices added / removed | `/auth/trusted-devices*` | `TRUSTED_DEVICE_ADDED`, `_REMOVED`, `_THEFT_DETECTED` | No | `TrustedDeviceIT` |
| Successful login | `/auth/login`, `/2fa/*`, `/google` | `login_history` | Yes | |
| Account locked by failed logins | `/auth/login` | `LOGIN_LOCKED`, once per lock, existing accounts only | No | `RateLimitLoginIT` |
| Google link / unlink | `/me/google-link` | `GOOGLE_ACCOUNT_*` on `users.events`; `google_email` in the `USER` snapshot | Partly | `GoogleLinkIT`, `AuditControllerIT` |
| Secondary email set / removed | `/me/secondary-email` | `secondary_email` and its verification in the `USER` snapshot | Yes | `AuditControllerIT` |
| Git provider link / unlink | `/me/git-links/*` | `GIT_PROVIDER_LINK` entries | Yes | `GitProviderLinkServiceTest`, `AuditControllerIT` |
| Assessment tokens revoked | `DELETE /auth/assessment-tokens/{attempt_id}` | `ASSESSMENT_TOKEN_REVOKED` with the service client and the attempt | No | `AssessmentTokenIssuanceIT`, `AssessmentTokenServiceTest` |

### Configuration and legal

| Action | Where it starts | What is recorded | Readable | Tests |
|---|---|---|---|---|
| Git-link requirement changed | `PUT /api/users/me/organization/settings/git-link` or `/api/users/platform/organizations/{id}/settings/git-link` | Organization settings | Yes | Pending organization-scoped integration coverage |
| Trusted-devices maximum changed | `PUT /api/users/me/organization/settings/trusted-devices` or `/api/users/platform/organizations/{id}/settings/trusted-devices` | `organization_trusted_devices_audit` (actor, value before and after; a save of the stored value writes nothing) | No | `OrganizationTrustedDevicesSettingsServiceTest` |
| Legal settings changed | `PATCH /api/users/admin/legal/settings` | `LEGAL_SETTINGS` entries | Yes | `AuditControllerIT` |
| Terms version created, edited, deleted, scheduled, cancelled | `/api/users/admin/legal/terms-versions*` | `terms_audit_log` | Yes (terms audit) | `TermsAuditEventRepositoryTest` |
| Terms version activated / retired | `TermsVersionActivationJob` | `terms_audit_log`, the system as actor | Yes (terms audit) | |
| Terms accepted, rejected, revoked | `/me/terms/*` | `terms_audit_log` | Yes (terms audit) | `TermsAcceptanceRecorderTest` |

## Not audited, on purpose

- **Each failed login.** It would record every address anyone types, registered or not, and an
  attacker could fill the table. Only the lock of an existing account is recorded.
- **Issuing assessment tokens.** Routine, one per attempt, and the history of the attempt belongs to
  the service that asks for it. Only the revocation is recorded.
- **Locks of the Google sign-in.** They are counted per Google id, once for every valid token and
  before any account is looked up, and a token that matches no account keeps counting. So such a
  lock says little about an account and often has none to attribute. Only the lock of a password
  login is recorded (`LOGIN_LOCKED`).
- **Profile, avatar, banner, notification preferences, onboarding and mini profile.** Personal data
  with little security value. Two of them have history tables (`user_profile_details_audit`,
  `notification_preferences_audit`) that are deliberately not exposed in `/admin/audit`.
- **`account deactivation` as a separate event on the audit topic.** The `USER` entries of
  `/admin/audit` already say it, and moving `ACCOUNT_DEACTIVATED` would break its consumers.

## Known limits

- The audit events above are Kafka-only: this service does not offer a way to query them. A
  queryable table of audit events for the actions that have no table behind them is a possible
  follow-up.
- `/admin/audit` does not store a name for the action. The rule that names it lives in one place,
  in SQL (`AuditLogSql`): the `action` of an entry and the order by action come from it, so a row
  is never grouped under a name it does not show. `changed_fields` is still computed by the
  service; `AuditControllerIT` pins that both read the same change.
- `sort=action` and `sort=entity` order by the code (`CREATED`, `USER`), not by the label a screen
  translates it to: the labels live in the client. Entries of one action or kind stay together;
  the order of the groups is that of the codes.
- Any order other than newest first is resolved by one query over every audited table
  (`AuditLogSql`), with no index behind the names, and reads the whole filtered log on each
  request. `sort=action` also compares each state with the one before it, for the rows that have
  an entry the filters match. That is fine for the size of this history and worth revisiting if it
  grows.
- `AuditLogSql` names tables and columns in SQL, so a rename is not caught by the compiler nor at
  startup. `AuditControllerIT` runs every order over every kind, so the build fails instead.
- The refusal that sets a login lock does a database lookup, a transaction and an outbox insert when
  the address has an account, and none of that when it has not. The answer is the same
  `too-many-attempts` for both, so the difference is only in timing, and only once per lock.
- `LOGIN_LOCKED` is written once per lock. If its write fails the marker is released, so the next
  refusal of that lock tries again; if Redis is the cause, that lock goes unreported.
- `ASSESSMENT_TOKEN_REVOKED` is written before the revocation is applied in Redis and rolls back with
  it, so an event without a revocation cannot happen. The opposite can, rarely: if the transaction
  fails to commit after Redis succeeded, the attempt is revoked and no event exists.
- Actions of the permissions model (packs, extras, denials, support grants) are not covered here;
  they live in the `feature/permissions` branch and must be added to the log when it is merged. That
  branch also touches `AuditQueryService` and the `UserAudit` snapshot, so merging it will need a
  small conflict resolution.
