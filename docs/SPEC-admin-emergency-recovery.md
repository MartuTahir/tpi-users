# Administrator emergency second factor — HU-9245

## Status and boundaries

The agreed policy is recorded in [DECISIONS-HU-9245.md](DECISIONS-HU-9245.md)
(#9380). Users implements restricted issuance and login-only consumption (#9381).
Independent manual verification (#9382) is **pending**; use the
[runbook](runbooks/admin-emergency-recovery.md). The three earlier local
investigation/ADR/validation documents are preserved historical material.

| Acceptance criterion | Current status |
|---|---|
| AC1 — restricted emergency issuance | Implemented, pending independent human acceptance verification. |
| AC2 — expiring, single-use factor after password verification | Implemented, pending independent human acceptance verification. |
| AC3 — audit and administrator-to-administrator alerts | Partially implemented and explicitly deferred for this integration. Mandatory security audit is implemented; administrator alert delivery is postponed. |

The tested optional Users email producer remains dormant and disabled by default.
This integration does not activate notifications, add consumer/template support or
claim end-to-end delivery. Full AC3 acceptance and the complete HU remain pending;
the original acceptance criterion and approved security policy are unchanged.

## Policy

- An authorized installation operator independently verifies the target identity.
  The interactive, non-web command checks the existing installation recovery
  secret against `users.breakglass.secret-hash`. There is no public issuance API.
- The target must be an existing, ACTIVE, non-deleted ADMIN at issuance and use.
  There is no minimum-other-admin requirement: the last ADMIN can recover.
- A code is valid from issuance until, exclusively, issuance plus 15 minutes,
  using the injected server `Clock`. Reissuance retires all older outstanding codes.
- Normal password login for the **same account** must first create a live Redis
  challenge. The code replaces only that login challenge's second factor.
- The code is single-use. It does not reset a password, disable TOTP, regenerate
  ordinary recovery codes, perform step-up, or authorize another operation.
- Existing sessions and TOTP configuration are preserved. Any subsequent TOTP
  maintenance uses its existing password/second-factor requirements.

## Components and credential handling

| Component | Responsibility |
|---|---|
| `AdminEmergencyEnvironment` | Early opt-in non-web guard and automatic isolation of unrelated runners, listeners, jobs and discovery before context creation |
| `AdminEmergencyRecoveryRunner` | Explicit opt-in, interactive non-web command; identity confirmation; hidden installation-secret input; one code reveal; closes its application context |
| `AdminEmergencyCredentials` | Existing BCrypt authority and `RecoveryCodes` CSPRNG/HMAC primitives, with an isolated emergency namespace |
| `AdminEmergencyRecoveryService` | Eligibility, issuance, password-challenge ownership, existing login-factor throttling, consumption and safe audit orchestration |
| `AdminEmergencyCodeRepository` | Transaction-aware JDBC access to isolated `admin_emergency_code` storage |
| `AdminEmergencyAudit` | Existing audit/mail publishers and transaction manager; gated intents and mandatory USED evidence before sessions |
| `CredentialService` / implementation | Existing auth-to-users boundary; locked eligible account and minimal other-administrator mailbox snapshots |
| `AuthService.verifyTwoFactor` | Narrow emergency branch; existing ordinary-factor and session issuance behavior |
| `VerifyTwoFactorRequest` | Additional login-only format; existing normalization and redacted representation |
| `EmergencyCodeFormat` | Shared emergency regex, routing recognition and digest normalization; ordinary factor syntax is unchanged |

The displayed form is `EM-XXXXX-XXXXX-XXXXX-XXXXX`: 20 random characters from
the existing 31-character recovery alphabet (approximately 99 bits). Hyphens,
whitespace and case are normalized. The emergency namespace cannot match a
six-digit factor or ten-character ordinary recovery code. The existing recovery
key is reused with the `ADMINEMERGENCY` purpose and owner UUID included in the
HMAC input. No emergency plaintext is persisted or placed in events. Only a
64-character HMAC-SHA256 digest, owner, reference and lifecycle timestamps are
stored. Losing or rotating the underlying TOTP key invalidates outstanding codes;
restore the correct installation key or reissue under the restored configuration.

`V106__admin_emergency_code.sql` adds the table without changing existing TOTP or
ordinary recovery-code tables. Rows are retained. A generated unique active-owner
column adds a database constraint against multiple outstanding codes. Expired
rows remain historical; reissuance retires them. JDBC and the existing JPA outbox
join the same datasource transaction.

## Transaction and concurrency model

1. Issuance locks the eligible account, retires outstanding rows, inserts the new
   digest, and writes `ADMIN_MFA_EMERGENCY_ISSUED` in one SQL transaction. The
   command receives plaintext only after commit. Failed issuance rolls back
   retirement as well as the new row and event.
2. Both public `AuthService.verifyTwoFactor` overloads dispatch without an outer
   SQL transaction. Emergency login first resolves the Redis password challenge.
   The existing `totp-login` per-user budget atomically counts each admitted
   attempt, including wrong codes and emergency use without TOTP. Refused requests
   do not enter SQL. Ordinary factors instead run verification and normal login
   completion together in an explicit REQUIRED transaction, including history;
   both overloads retain the same commit/rollback behavior without self-proxying.
3. A `REQUIRES_NEW` SQL transaction locks and rechecks the account, conditionally
   updates one live, unexpired digest, atomically consumes the Redis challenge
   and checks its owner, snapshots eligible recipient mailboxes, queues optional
   email intents when enabled, and writes `ADMIN_MFA_EMERGENCY_USED`. These SQL
   writes succeed or roll back together. Concurrent issuance and consumption
   serialize on that account; SQL predicates and constraints provide additional protection.
4. Only after this SQL transaction commits does the normal session/token path
   run in a separate REQUIRED transaction. No suspended outer transaction holds
   an extra connection during emergency consumption or rejection recording.
   The shared session-issuance path preserves develop's device-history write after
   Redis session persistence and token signing. The controller resolves one
   `ClientContext`, passes it to authentication and writes the existing session
   cookies plus `fu_did`, with the unchanged `expires_in`-only body. Ordinary 2FA,
   Google and invitation logins retain the same device path. A successful
   factor-use event is not proof that a session response reached the browser.

SQL and Redis are **not a distributed transaction**. The safe tradeoffs are:

| Failure boundary | Result and operator action |
|---|---|
| Issuance row/event or SQL commit fails | No code is revealed; old committed code remains valid if retirement rolled back; inspect non-secret evidence before reissuing |
| Missing/unreadable challenge or login-budget refusal/failure | No session and no durable write; fixed-cardinality rejection counter increments |
| Challenge consumption, enabled mail intent, mandatory used event, SQL pre-commit or JDBC commit before server commit fails | No session; SQL code/audit/mail intents roll back; Redis challenge may already be spent, so start a fresh password login |
| SQL commit outcome is ambiguous | No session is issued from the failed call; inspect the committed reference and audit, then reissue if needed; never clear `used_at` |
| Throttle clearing, Redis session writes, signing, completion transaction or response fails after consumption commit | Code remains spent with durable use evidence; no replay; start over with operator reissuance when needed |
| Independent rejection audit also fails | Original operation still fails closed; evidence cannot be guaranteed while its SQL infrastructure is unavailable |
| Kafka is unavailable | Committed outbox evidence remains; existing leased/fenced retry and parking policy applies; no immediate publication or delivery guarantee |
| Device-history persistence fails after session/token issuance | Existing best-effort device tracking does not fail the login; mandatory emergency consumption and audit remain committed |

Tests inject both SQL **pre-commit** and actual JDBC `Connection.commit()` failures
before delegating to the server; they do not simulate every ambiguous network or
lost-acknowledgment outcome. Redis proof is intentionally consumed before SQL
commit: moving it to after-commit could commit use before discovering missing or
wrong-owner proof. A rollback never restores that proof; a fresh password login
is required. The LOGIN budget clears only after successful consumption commit.
The existing session implementation can leave
server-side session metadata after a later signing/response failure. The injected
signing failure returns no cookies; delivery of a lost or partial HTTP response
is inherently ambiguous. This feature does not redesign sessions, and an
ambiguous response must never resurrect a committed code.

## Security events and notification dependency

All three version-1 events use the existing configurable
`users.kafka.topics.identity-audit-events` (default `identity.audit.events`),
existing envelope and transactional outbox. Aggregate type is `user`, aggregate
ID and Kafka key are the target UUID. Payloads are snake_case and add `user_id`.
The existing poller preserves the envelope `event_id` across publication retries.

| Event | Payload beyond `user_id` |
|---|---|
| `ADMIN_MFA_EMERGENCY_ISSUED` | `recovery_reference`, `issued_at`, `expires_at`, `method=INSTALLATION_OPERATOR_CLI` |
| `ADMIN_MFA_EMERGENCY_USED` | `recovery_reference`, `occurred_at`, `method=PASSWORD_PLUS_EMERGENCY_CODE`, `recipient_ids`, `alert_status` |
| `ADMIN_MFA_EMERGENCY_REJECTED` | `occurred_at`, fixed `reason` |

Durable rejections distinguish installation-secret, eligibility, admitted login-factor
and infrastructure categories without supplied credentials or arbitrary input.
Durable login rejection work starts only after resolving password proof, confirming
that its owner holds the ADMIN role, and passing the existing account budget.
Missing/unreadable challenges, owners without the ADMIN role and refused/unavailable
budgets do not create SQL/outbox rows and an owner without the role spends no budget.
An administrator whose state changed after the password proof (deactivated, deleted)
still gets the durable rejection. Instead, the existing Micrometer registry provides
`users.auth.emergency.rejections` with only the `reason` tag and four fixed values:
`MISSING_PASSWORD_CHALLENGE`, `CHALLENGE_LOOKUP_FAILURE`, `LOGIN_BUDGET_REJECTED` and
`NOT_AN_ADMINISTRATOR`. No account, challenge, supplied code or other untrusted
value becomes a metric label. Counters are process-local, non-durable observations;
their retention requires the existing metrics scraping infrastructure. Existing
request status logs remain unchanged. There is no anonymous/global shared lockout.
Admitted failures retain independent durable rejection attempts; issuance/use audit
is mandatory and unchanged. This avoids durable amplification from public invalid
or already-blocked requests without suppressing successful recovery evidence.
The default Redis policy admits bursts of five attempts, then progressive locks
starting at 30 seconds and doubling to a 15-minute cap (24-hour strike retention).
The counter resets on lock, so another burst is available after lock expiry; this
is not an absolute five attempts over the whole configured 15-minute window.
The Lua increment and lock decision are atomic under concurrent wrong guesses.
Invalid, expired, retired, used, wrong-owner and ineligible-account factors receive
the same `invalid-code` problem response; malformed DTO input retains `validation`,
and the existing limit returns 429. Infrastructure failures preserve their failure
status rather than being misrepresented as invalid credentials.

Recipients are the other ACTIVE, non-deleted ADMINs at consumption time. The
recovering account, other roles, deleted and pending/deactivated accounts are
excluded. Blank, null, malformed, control-character-containing and overlength
mailboxes are excluded using existing validation infrastructure. No address is
included in audit metadata or rejection logs. Snapshot eligibility is not a
delivery-time eligibility recheck. Empty recipients do not block recovery.

`alert_status` is `NO_ELIGIBLE_RECIPIENTS` for an empty usable set,
`DELIVERY_DISABLED` for eligible recipients with the flag off, or `OUTBOX_QUEUED`
after enabled intents are persisted. None means delivered. `recipient_ids` contains
only snapshot UUIDs, never email addresses.
Recovery without mail is intentional for the default-off gate and the last ADMIN;
the runbook explicitly warns operators to inspect this durable status. Audit
unavailability still blocks recovery. No extra credential-bearing or repeated
warning logs are added to the public request path.

### Gated producer contract

`users.admin-emergency-recovery.notifications-enabled` defaults to false, including
when omitted; environment binding is `ADMIN_EMERGENCY_NOTIFICATIONS_ENABLED`.
With the flag off, mandatory audit/recovery still work and no emergency mail intent
is created. With it on, the existing `NotificationEventPublisher`,
`NotificationEventWire`, `MailRequestedPayload`, `AccountEventPublisher`, outbox and
poller are reused. There is no new SMTP or Kafka framework.

- Topic: existing configurable `users.kafka.topics.notifications-events`, default
  `notifications.events`. Type: `EMAIL_ADMIN_MFA_EMERGENCY_USED`, version 1.
- Existing snake_case envelope: `event_id`, `event_type`, `event_version`,
  `timestamp`, `producer=tema-01-users-service`, `payload`.
- One request per recipient: aggregate type `user`, aggregate ID and Kafka key
  are the recipient UUID. Payload is `to`, `variables`, `correlation_id`.
- `correlation_id` is the non-secret recovery reference. Variables are exactly
  `adminId` (recovered UUID), `recoveryReference`, and `occurredAt` (UTC instant),
  all strings. Map variable names deliberately retain the existing camelCase
  template convention. No code, digest, password, installation secret, cookie,
  JWT, arbitrary free text or recipient list is sent.
- Each recipient has a distinct event ID. Existing retries preserve that ID and
  payload. SQL consumption, mandatory audit and enabled intents are atomic;
  Kafka I/O happens only later. Delivery is at-least-once: acknowledgment before
  marking SQL published can cause duplicates; Notifications must be idempotent.
  The shared correlation reference groups one recovery's alerts; it is not an
  idempotency key. The pinned `MailDispatchService.dispatch` checks
  `repository.findByEventId(envelope.eventId())`; `rememberCorrelation` only
  attaches metadata. Three-recipient tests assert distinct IDs, recipient keys
  and stable IDs/payloads across a failed and successful publication of every intent.
- Disabling the flag stops new intents only. Already queued, parked or published
  events are not canceled; use existing outbox operations, never ad-hoc deletion.
  The flag does not backfill recoveries performed while disabled.

### External Notifications contract gap

**The missing dedicated mail catalog/template is the immediate external blocker.**
The broader hardcoded event routing is an extensibility/service-contract deficiency
in Notifications: it creates architecturally unnecessary cross-team coupling for
new security events. This is a source-level assessment, not a deployment claim.
Read-only evidence is pinned to `tpi-notifications` commit
`880bb7bc89217686a0a4e24002994a9accc1ed9b`:

- The [system listener](https://github.com/2026-P4-BE/tpi-notifications/blob/880bb7bc89217686a0a4e24002994a9accc1ed9b/notificaciones/src/main/java/com/utn/socialnotifications/notifications/listener/SystemEventsListener.java#L38-L46)
  uses a static in-app event allowlist. Its EMAIL routing delegates to the separate
  mail pipeline; that allowlist is **not** a gate on the email consumer.
- [RecipientPolicy](https://github.com/2026-P4-BE/tpi-notifications/blob/880bb7bc89217686a0a4e24002994a9accc1ed9b/notificaciones/src/main/java/com/utn/socialnotifications/notifications/service/RecipientPolicy.java#L23-L54)
  hardcodes per-type policies, while
  [NotificationRecipientResolver](https://github.com/2026-P4-BE/tpi-notifications/blob/880bb7bc89217686a0a4e24002994a9accc1ed9b/notificaciones/src/main/java/com/utn/socialnotifications/notifications/service/NotificationRecipientResolver.java#L50-L63)
  resolves particular student/teacher/configured-admin fields. Arbitrary
  `recipient_ids` in a Users audit event do not produce generic in-app fanout.
  Dynamic template approval/rendering alone does not bypass this event routing.
- The separate [MailEventConsumer](https://github.com/2026-P4-BE/tpi-notifications/blob/880bb7bc89217686a0a4e24002994a9accc1ed9b/notificaciones/src/main/java/com/utn/socialnotifications/notifications/channels/mail/listeners/MailEventConsumer.java#L85-L88)
  accepts `EMAIL_` types, and a reusable single-address mail-request DTO exists.
  Users reuses that contract. However,
  [TemplateCatalog](https://github.com/2026-P4-BE/tpi-notifications/blob/880bb7bc89217686a0a4e24002994a9accc1ed9b/notificaciones/src/main/java/com/utn/socialnotifications/notifications/channels/mail/catalog/TemplateCatalog.java#L25-L40)
  requires per-type catalog/template registration, and
  [MailDispatchService](https://github.com/2026-P4-BE/tpi-notifications/blob/880bb7bc89217686a0a4e24002994a9accc1ed9b/notificaciones/src/main/java/com/utn/socialnotifications/notifications/channels/mail/core/MailDispatchService.java#L58-L60)
  fails an unknown template terminally. Prefix acceptance does not mean delivery.

Notifications must register the dedicated type, subject, template and safe required
variables, deploy a compatible consumer, and provide idempotency/acceptance/delivery
evidence before activation. The existing `EMAIL_BREAKGLASS_ALERT` describes
**new-account creation** and is not reused. Users does not consume delivery results;
SMTP acceptance is not proof of inbox receipt. No other repository is changed.

## Compatibility and verification

The legacy `AdminRecoveryCommand.recover()` and its runner still create new
administrators under their existing rules. Email OTP, app TOTP, ordinary recovery
codes, Google sign-in, refresh, logout, cookies, gateway gates and existing
concurrent sessions retain their contracts. Only login's verification DTO gains
the emergency format; other factor DTOs and the shared factor router do not.

The automated feature suite uses real Testcontainers MySQL/Redis, an injected
mutable clock and latch-based concurrent requests. It covers issuance authority,
eligibility, storage redaction, exact expiry, password prerequisite, ownership,
replay, reissuance, concurrent issuance/use, throttling, mandatory-outbox and
pre-commit failures, Redis failures, signing failure, TOTP/session compatibility
and empty-recipient behavior. Real SQL recipient selection excludes the recovering
account, pending/deactivated/deleted administrators and other roles. Additional
tests cover vanished/changed-owner challenges at atomic consumption, rate-store
failure, rejection-audit failure, fixed metric cardinality, and repeated public
unknown/blocked requests without outbox growth or legitimate-account lockout.
Actual non-web Boot startup reaches the headless console guard and closes without
issuance; the interactive console success path remains independent manual work.
The empty-recipient boundary test stubs the resolver;
the last-admin operational scenario remains on the independent checklist.
The existing Kafka integration suite verifies both committed USED and enabled mail
events reach their actual topics with stable IDs and exact persisted payloads.
Eight enabled-producer integration tests cover recipient/address exclusions,
empty recipients, atomic rollback on a later mail intent or mandatory audit failure,
postcommit session failure, concurrency, and controlled broker-failure retry with
stable event ID/payload. Default-off recovery coverage asserts no emergency intent.

### Observed red–green–refactor evidence

| Behavior | Observed RED | GREEN and subsequent refactor |
|---|---|---|
| Login emergency format | Existing DTO rejected the valid emergency form | Extended only the login DTO; format and redaction test passed |
| Issuance | Focused tests could not compile without the new service | Four real-MySQL issuance tests passed after adding isolated persistence and mandatory issuance evidence |
| Login consumption | Correct password plus issued emergency code returned 400 instead of 200 | Narrow login branch passed password/challenge, use, expiry and ownership tests |
| Rejection after mandatory used-event failure | Expected rejection event count 1, observed 0 | Independent rejection audit added; rollback and fresh-password retry passed |
| Rejection after issuance-event failure | Expected rejection event count 1, observed 0 | Shared failure recording added; old-code retirement rollback passed |
| Historical lookup failure audit | Original implementation expected an unattributed durable rejection | Superseded by the bounded pre-admission telemetry correction below; no placeholder account is now used |
| Unbounded public rejection persistence (final review) | Five selected tests ran: four failed, zero errors/skips. 32 unknown requests added 32 rows; 12 blocked requests added 12 rows; Redis lookup failure added a row; unavailable audit changed unknown-challenge 400 to 500 | Move challenge/budget admission outside durable failure recording; three fixed metric series. All 24 recovery ITs passed immediately after the correction, followed by additional review regressions |
| Enabled emergency mail producer | Six selected tests ran: four failures and one missing-intent lookup error, zero skips; empty recipients already passed | Reused transactional mail publisher behind default-off flag; all six passed, then added audit-failure/address regressions and real Kafka mail assertions |

After functional green, credential primitives and the existing transaction/outbox
adapter were extracted into cohesive components to satisfy constructor-size rules.
Focused feature/Kafka tests and Checkstyle/PMD passed after the refactor; quality
rules and architecture boundaries were not relaxed. Additional concurrency and
compatibility tests extend coverage; they are not claimed as separate observed REDs.
The rejection-persistence failure regression already passed before the final fix;
it confirms existing error preservation and is not claimed as an observed defect.

Run `./mvnw clean verify` for the complete unit, integration, migration, architecture,
Checkstyle and PMD checks. Automated verification is separate from independent
manual acceptance; see the runbook for evidence boundaries and #9382 sign-off.

### Baseline automated verification before PR review

`./mvnw clean verify` completed with **BUILD SUCCESS** on
**2026-10-16 at 19:23:58 UTC**, taking **8 minutes 3 seconds**.

| Suite | Reported cases | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| Surefire | 804 | 0 | 0 | 4 |
| Failsafe | 838 | 0 | 0 | 1 |
| Total | 1,642 | 0 | 0 | 5 |

The baseline XML reports confirmed **1,637 executed successes**. All five skips belong to
the existing optional DB-IP fixture (`MmdbGeoLocatorTest` and `LoginHistoryGeoIT`);
no emergency recovery test is skipped. The feature contributes 40 dedicated cases,
including the added emergency Kafka scenario; the new email enum member also adds
two cases through existing parameterized registry tests.

Checkstyle reports zero violations; PMD and architecture checks pass. Flyway
validates 75 migrations through V106 against MySQL 8.4.11. The first complete run
after the producer addition passed its tests but exposed a mailbox-length magic
number; the constant and documentation corrections were followed by this full
successful rerun. Quality configurations and architecture rules were not changed.

Independent #9382 acceptance and external Notifications delivery remain pending
regardless of automated results.

### PR review findings and regression evidence

| Observation | Classification and decision | Automated evidence |
|---|---|---|
| 1. Missing failed-attempt increment | Not confirmed. The existing Redis Lua admission operation already increments every admitted attempt atomically; adding another increment would double-count. The budget bounds bursts, not all attempts across an entire window after a lock expires. | Sequential wrong guesses observe counters 1 through 5. A 24-request concurrent burst admits 5 invalid guesses and blocks 19. |
| 2. Unbounded durable rejection growth | Not confirmed for the reviewed implementation. Challenge lookup and LOGIN admission precede durable failure recording. Unknown and blocked requests use three fixed-cardinality metric series. | Unknown-request and blocked-request loops leave the outbox unchanged; the concurrent burst persists exactly 5 rejection events and no session. |
| 3. Suspended outer JDBC transaction | Confirmed resource-exhaustion risk. Both public verification overloads now dispatch without opening an outer transaction. Ordinary verification and completion share an explicit REQUIRED transaction; emergency consumption commits independently before completion starts. | The new admission assertion failed against the previous implementation because a transaction was already active. Both entry points now reach admission with no transaction or active pool connection; two synchronized HTTP requests complete with a pool of 2. Behavioral ordinary-flow tests verify commit and rollback for both overloads. |
| 4. Redis consumption before SQL commit | Intentional fail-closed cross-store boundary. Redis is not enlisted in MySQL. Restoring a challenge or accepting it after SQL use would weaken single-use behavior. A failed SQL transaction can require fresh password proof; this is now explicit operational guidance. | Mandatory-audit, precommit callback and actual JDBC `commit()` failure tests show no USED/code mutation or session, an unavailable old challenge, and successful recovery with a fresh password challenge. A postcommit completion failure leaves the code spent. |
| 5. Runner order does not isolate startup | Confirmed defect. A Boot environment postprocessor now rejects missing/web mode before context creation and forces unrelated runners, listeners, jobs, discovery and downloads off before lifecycle startup. Runner ordering is no longer relied upon. | Actual non-web Boot startup observes only the emergency runner, stopped Kafka containers, zero scheduled tasks and no Eureka client, even with conflicting true command-line flags. It then closes at the headless console guard without issuance. Unit cases reject missing, servlet and reactive modes and preserve normal/legacy configuration. |
| 6. Shared correlation could deduplicate recipients | Not confirmed. Correlation identifies the common recovery operation; each recipient gets its own event ID and aggregate key. The pinned Notifications `MailDispatchService` deduplicates on `eventId`, not correlation. | Exactly 3 recipients produce distinct event IDs and recipient keys with one shared reference. Each event survives a failed broker attempt and succeeds on retry with the original ID and payload; USED remains singular. |
| 7. Recovery without email delivery | Intentional availability policy. The last administrator must remain recoverable, and Notifications support remains an external default-off dependency. Mandatory USED evidence records `NO_ELIGIBLE_RECIPIENTS`, `DELIVERY_DISABLED` or `OUTBOX_QUEUED`. The runbook now prominently warns that recovery does not imply email delivery. | Default-off, empty-recipient, recipient-filtering and enabled-producer tests preserve mandatory audit and recovery behavior. External delivery and independent last-admin acceptance remain pending. |
| 8. Immutable installation-secret copy | Bounded hardening applied. The runner passes a `CharBuffer` over its owned array and wipes that array in `finally`, removing its explicit String copy. Spring Security 7.1.1 still calls `CharSequence.toString()` internally before BCrypt; complete heap zeroization is not claimed. | The actual BCrypt authorization test accepts a CharBuffer and verifies the owned array can be wiped. Dependency bytecode inspection confirms the remaining internal conversion. |
| 9. Duplicated emergency format | Maintainability improvement applied. A pure `EmergencyCodeFormat` owns emergency syntax, normalization and routing; the DTO shares its regex and generation shares its prefix. Ordinary-factor syntax is preserved. | Parameterized cases cover case/separator normalization, valid alphabet, excluded symbols, malformed length/prefix, null/empty input and unchanged TOTP/ordinary recovery acceptance. |

These review regressions use automated fixtures only. No interactive issuance or
independent manual acceptance was performed. Quality rules, migration history,
external services and repository directives remain unchanged.

### Automated verification after PR review (before develop integration)

`./mvnw clean verify` completed with **BUILD SUCCESS** on
**2026-10-17 at 10:47:46 UTC**, taking **7 minutes 59 seconds**, with no test
exclusions or skip flags.

| Suite | Reported cases | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| Surefire | 828 | 0 | 0 | 4 |
| Failsafe | 845 | 0 | 0 | 1 |
| Total | 1,673 | 0 | 0 | 5 |

There are **1,668 executed successes**. The five existing skips are the optional
DB-IP cases in `MmdbGeoLocatorTest` and `LoginHistoryGeoIT`; no emergency test is
skipped. The XML reports include 29 recovery cases, 8 notification cases, the
actual CLI startup regression and 4 behavioral transaction cases. All 8
architecture checks pass. Checkstyle reports zero violations and PMD 7.7.0 passes.

The build ran under WSL Ubuntu with Java 21.0.12.1, Spring Boot 4.1.1,
Testcontainers 2.0.5 and Docker 29.1.3. Real containers included MySQL 8.4.11,
Redis `7-alpine`, Kafka `3.8.0` and Garage `v2.3.0`. Flyway validated 75 migrations
through V106.

Earlier complete runs exposed a pre-existing `AvatarStorageIT` startup race:
Garage's S3 port and local node ID became available before its RPC server, so
layout assignment failed. The fixture now waits for `/garage status` to succeed
before assignment, polling in the initializing thread. Its 8 cases passed in
isolation and in the final complete build. No avatar production behavior or test
assertions were changed.

### Develop integration — 2026-10-17

The integration baseline is develop `d2c8a434d33ab246ae35e2d7c1804c5dae240d57`,
merged normally into the previously reviewed feature HEAD
`dc317c9e93b0486a8f72f16a128b4a69aa07a02a`. The constructor conflict in
`AuthService` was resolved by retaining both emergency recovery/TransactionTemplate
and `DeviceHistoryService`. The auto-merged controller retains device cookies and
the emergency-code API description; application configuration retains every develop
property and the default-off emergency notification flag. No Flyway version
collision occurred and no historical migration was changed.

The new Backoffice domain refresher and parameter listener are excluded only in
the emergency issuance process, preserving CLI isolation from asynchronous work.
Normal service startup keeps both components. Regression coverage combines real
SQL/Redis emergency login with cookie and device assertions, pool-of-two concurrent
redemption, mandatory-audit/JDBC/session/signing/completion failures, best-effort
device-store failure and ordinary TOTP/recovery, Google and invitation logins.
Invalid-code responses also retain develop's additive Problem Details fields.

AC1 and AC2 remain implemented but pending independent human verification. AC3 is
partially implemented and intentionally deferred: mandatory audit remains required,
administrator notifications stay default-off, and no external acceptance or email
delivery is claimed. No manual application or interactive issuance tests were run.

The final `./mvnw clean verify` completed with **BUILD SUCCESS** on
2026-10-17 at 11:46:17 UTC, in 5 minutes 34 seconds, without test skips/exclusions
added for the merge or weakened quality gates:

| Suite | Reported | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| Surefire | 946 | 0 | 0 | 4 |
| Failsafe | 873 | 0 | 0 | 1 |
| Total | 1,819 | 0 | 0 | 5 |

There were **1,814 successful executions** and the same five pre-existing optional
DB-IP skips (`MmdbGeoLocatorTest`: four; `LoginHistoryGeoIT`: one). All 31 emergency
recovery integration cases, the isolated CLI startup, four ordinary transaction
cases and eight dormant notification-producer cases passed. Device-store,
device-signal, context/cookie, Google, invitation, refresh and revocation regression
suites passed. Checkstyle reported zero violations, PMD 7.7.0 passed and all eight
architecture checks passed. Flyway validated 75 migrations through V106 against
real MySQL 8.4.11; Redis 7-alpine, Kafka 3.8.0 and Garage v2.3.0 Testcontainers also
ran. The environment remained Java 21.0.12.1, Boot 4.1.1, Testcontainers 2.0.5 and
Docker 29.1.3 on WSL Ubuntu. This local verification is not GitHub CI or human
acceptance evidence.
