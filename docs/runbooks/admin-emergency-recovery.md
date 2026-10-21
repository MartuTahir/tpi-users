# Administrator emergency recovery — operator and independent validation runbook

## Status

This runbook covers HU-9245 for an **existing** administrator who cannot answer
their normal second factor. Policy: [decisions](../DECISIONS-HU-9245.md).
Design, failure semantics and event fields: [specification](../SPEC-admin-emergency-recovery.md).
It does not describe the older command that creates a new administrator.

**Independent verification #9382: NOT EXECUTED / NOT ACCEPTED.** An independent
person must execute the applicable checklist in an authorized validation
environment and record non-secret results. Automated tests do not fill these boxes.
**AC1 and AC2:** implemented, pending independent human acceptance verification.
**AC3:** partially implemented and explicitly deferred. Mandatory audit remains
implemented; administrator-to-administrator alert delivery is postponed and full
AC3 acceptance has not been achieved. The optional producer remains default-off;
this integration claims neither complete HU acceptance nor end-to-end mail delivery.

## Operator prerequisites

1. Independently verify the person's identity and the existing account UUID using
   the installation's established recovery procedure. The operator must be
   authorized to use the installation recovery secret. No approval-tracking
   application or new formal approval workflow is required by this feature.
2. Confirm the target is an ACTIVE, non-deleted ADMIN. The last ADMIN is eligible.
   Obtain the same account's normal password login through the normal user flow;
   the operator does not need to receive or record the person's password.
3. Use the deployed Users artifact containing Flyway V106, a genuine interactive
   console and the existing trusted installation configuration: MySQL, Redis,
   RS256 keys, TOTP encryption/recovery key and BCrypt installation-secret hash.
   The CLI must use the **same database and keys** as the serving installation.
4. Keep credentials out of shell arguments, shell history, process listings,
   request/response tracing and captured terminal transcripts. The CLI reads the
   installation secret with echo disabled. Its code output is intentionally
   sensitive; reveal it once only to the verified person through the established
   restricted recovery channel. Retain the non-secret reference, not the code.

## Issue a code

In a restricted interactive terminal with the existing installation configuration
already supplied through its usual protected configuration mechanism:

```bash
java -jar target/tpi-users-2.1.0.jar \
  --spring.main.web-application-type=none \
  --users.admin-emergency-recovery.run=true
```

Use the installation's packaged artifact path when it differs. Building the jar
is `./mvnw clean verify`; no deployment definition or published port is required
for this one-shot non-web process. An early Boot environment hook requires the
explicit non-web setting before creating the context. It automatically disables
bootstrap, the legacy runner, outbox polling, Kafka listener startup, scheduled
reconciliation/purge/expiration/asset work, geo downloads and discovery, even if
installation configuration or command arguments enable them. This isolation only
applies to the issuance process; the serving installation continues normal work.
The develop integration also excludes the Backoffice domain refresh executor and
its parameter-change listener from this one-shot process.

The command asks for the existing ADMIN UUID, confirmation `VERIFIED` after
independent identity verification, and the installation recovery secret. It
validates authority and current eligibility, commits the digest and issuance
event, then displays the reference, UTC expiry and code once. It exits and closes
its context. Missing console, web mode, absent/wrong installation-secret hash,
ineligible account or mandatory SQL/audit failure prevents issuance/reveal.

The input `char[]` is passed as a `CharBuffer` and wiped in `finally`; the runner
does not create its own immutable copy. Spring Security 7.1.1's BCrypt encoder
inherits a `matches` implementation that calls `CharSequence.toString()`, so
verification still requires an internal immutable copy. The generated code is
also an in-memory string; the implementation cannot promise complete heap
zeroization. Keep heap dumps and
terminal capture out of the recovery procedure. The actual non-web Boot/headless
guard is automated; interactive success and secure handoff remain #9382 work.

Reissuing invalidates all earlier outstanding emergency codes for this account.
Do not run the legacy `users.breakglass.run` mode to recover an existing account's
second factor: that mode has different account-creation semantics.

## Complete login

1. The person signs in with the existing account's normal email and password.
   The standard login response provides `challenge_id`; no session is issued yet.
2. While both the password challenge and the 15-minute emergency code remain
   valid, submit `challenge_id` and the emergency `code` to the existing gateway
   route `POST /api/users/public/auth/2fa/verify`. JSON fields and the route are
   unchanged. Hyphens, whitespace and case are normalized.
3. Success returns the standard `expires_in` body, `fu_at` / `fu_rt` HttpOnly
   session cookies and develop's `fu_did` HttpOnly device cookie. The same resolved
   client context reaches authentication and cookie issuance; device history is
   recorded after successful session persistence and signing. Cookie paths,
   SameSite and Secure policy are unchanged. No bearer tokens are added to the
   JSON body. Existing TOTP configuration and other sessions remain in place.
4. A second use, wrong-owner challenge, retired/expired code or changed account
   eligibility returns `invalid-code` with no new cookies. Existing login-factor
   throttling applies. Obtain a fresh password challenge if its lifetime elapsed;
   a fresh challenge does not extend the emergency code's expiry.

Use the existing API client if a frontend input currently limits code length;
frontend support for the longer format was not changed in this Users task. Avoid
putting credentials in command-line `curl` bodies or saving request collections
with populated secret fields.

## Evidence without credentials

Record the target UUID, recovery reference, relevant timestamps, safe HTTP status
and problem `type`, event IDs and publication state. Never copy a code, password,
installation secret, digest, cookie, JWT or sensitive request body into evidence.

The following read-only queries intentionally omit the credential digest. Replace
the example UUID with the non-secret recovery reference through the installation's
normal database client:

```sql
SELECT id, user_id, issued_at, expires_at, used_at, retired_at
FROM admin_emergency_code
WHERE id = '00000000-0000-0000-0000-000000000000';
```

For the target account, inspect the existing `outbox_events` tooling/read-only
view for `ADMIN_MFA_EMERGENCY_ISSUED`, `ADMIN_MFA_EMERGENCY_USED` and relevant
`ADMIN_MFA_EMERGENCY_REJECTED` events. Inspect safe payload metadata and compare
the envelope event ID with Kafka evidence. Keep these boundaries distinct:

1. **SQL committed:** code lifecycle and mandatory event are durable together.
2. **Outbox publication:** the existing poller successfully published the event.
3. **Notifications accepted:** requires an agreed, deployed emergency alert contract;
   Users produces gated requests but does not observe downstream acceptance.
4. **Delivered:** requires downstream delivery evidence; SMTP acceptance alone is
   not inbox receipt. This runbook cannot currently mark delivery as passed.

`recipient_ids` lists other ACTIVE, non-deleted ADMINs with usable mailboxes at
consumption time, excluding the recovering administrator. Null, blank, malformed,
overlong and control-character addresses are excluded. The audit contains IDs,
not addresses. `NO_ELIGIBLE_RECIPIENTS` is an explicit empty recipient set and does
not block use; `DELIVERY_DISABLED` means the default-off gate prevented requests;
`OUTBOX_QUEUED` means mail intents committed, not that delivery occurred. Do not
interpret the legacy `EMAIL_BREAKGLASS_ALERT` as this recovery alert.

**Operational warning:** recovery can succeed without any email being requested
when delivery is disabled or no eligible other ADMIN exists. This intentionally
keeps the last ADMIN recoverable. Operators must inspect the mandatory USED audit's
`alert_status`; successful login is not evidence of an alert. Mandatory audit
persistence still fails closed. No additional per-request warning log is emitted.

## Deferred administrator notifications — keep disabled

The property `users.admin-emergency-recovery.notifications-enabled` (environment
`ADMIN_EMERGENCY_NOTIFICATIONS_ENABLED`) defaults to `false`. Keep it disabled
throughout this integration and its manual acceptance. A future, separately scoped
activation would require the Notifications team to agree and deploy the dedicated
`EMAIL_ADMIN_MFA_EMERGENCY_USED` version-1 catalog entry, subject/template and
required safe variables. Follow the [contract and pinned source evidence](../SPEC-admin-emergency-recovery.md#external-notifications-contract-gap).
The separate in-app allowlist is not the mail consumer's gate: the immediate
mail blocker is its missing dedicated catalog entry and `UNKNOWN_TEMPLATE`
terminal outcome.

Do not activate the producer or run enabled-delivery acceptance for this iteration.
Existing automated producer tests remain as future-compatible implementation
evidence. Verify the disabled case still commits mandatory USED evidence without
an emergency mail intent. Disabling stops new intents only: it does not cancel
already queued/published/parked events or backfill disabled-period uses. Recovery
does not require Notifications availability or another eligible administrator.

## Bounded rejection evidence

Missing/unreadable password challenges and login-budget refusal/failure do not
write outbox rows. Observe `users.auth.emergency.rejections` through the existing
metrics infrastructure with fixed `reason` values `MISSING_PASSWORD_CHALLENGE`,
`CHALLENGE_LOOKUP_FAILURE`, and `LOGIN_BUDGET_REJECTED` (Prometheus uses its normal
counter naming convention). These counters are non-durable and reset on restart;
retain scraped metrics and existing request-status evidence when investigating
repeated public rejections. No supplied UUID or code becomes a metric label.
Admitted account-bound failures still attempt durable rejection evidence within
the existing per-user login budget. Successful issuance/use evidence is mandatory.
The Redis Lua check atomically increments every admitted attempt, including wrong
codes. With the default configuration, five attempts are admitted before a lock;
requests during the lock do not add SQL rejection rows. On lock expiry a new burst
is available, with progressive locks (30 seconds, doubling to 15 minutes; strikes
retained for 24 hours). This is bounded bursts with lockouts, not an absolute five
attempts across the entire 15-minute window. Successful committed consumption
clears the LOGIN budget; failures do not. Other accounts retain independent budgets.

## Failure handling

- Issuance failure: no code should be revealed. Inspect the reference/event state
  before retrying. A rolled-back reissuance leaves the previous committed code
  intact; a lost output after commit requires a new issuance, not plaintext lookup.
- Failure before consumption commit: no session is issued; the SQL code may remain
  unspent while its Redis password challenge has already been consumed. Start a
  fresh password login and retry only if the code remains valid and unspent.
  The old challenge remains invalid after rollback. Redis is not restored in an
  after-commit callback: password proof must be consumed before granting access,
  and SQL and Redis cannot commit atomically.
- Failure after consumption commit, including session creation/signing or a lost
  HTTP response: the code stays spent and its use evidence remains. Reissue when
  another attempt is required. Never clear lifecycle timestamps or restore a code.
- Ambiguous SQL commit: inspect durable state first; do not infer rollback from a
  transport error. A failed request does not proceed to session issuance.
- Database/audit unavailable: fail closed. Rejection evidence may itself be
  unavailable; do not claim complete evidence during that outage.
- Device-history unavailable: develop's existing best-effort tracking does not
  prevent login. It cannot undo committed emergency consumption/audit. A session
  or signing failure before tracking produces no successful device record. A
  signing/response failure can leave existing server-side session metadata.
- Enabled mail-intent persistence failure: fail closed and roll back code use,
  mandatory USED audit and earlier mail intents together. A fresh password
  challenge may be needed because Redis is not enlisted in the SQL transaction.
- Kafka unavailable/parked event: use existing outbox retry/parking procedures.
  Committed code use, audit and mail intents remain durable. Retry retains the
  event ID and payload; at-least-once publication requires consumer idempotency.
  Recipients share the recovery correlation reference but have distinct event IDs;
  the reviewed Notifications consumer deduplicates by event ID, not correlation.
  Do not delete evidence or invent a new mail mechanism.
- Existing TOTP-key loss/rotation: use the existing installation key recovery
  procedure. This mechanism does not bypass startup key requirements.

## Independent #9382 checklist

Record verifier, date, artifact commit/version, environment, safe references and
PASS/FAIL/NOT RUN for each row. Leave all rows unaccepted until executed.

| Check | Expected result | Result / non-secret evidence |
|---|---|---|
| Restricted interactive CLI | Explicit non-web mode; secret not echoed; context exits; code shown once after commit | NOT RUN |
| Headless/web-mode attempt | No code issued/revealed | NOT RUN |
| Missing/wrong installation secret | No issuance; safe rejection evidence where SQL is available | NOT RUN |
| Target eligibility | Unknown, non-ADMIN, pending, deactivated and deleted targets denied | NOT RUN |
| Last eligible ADMIN | Existing last ADMIN can recover; empty recipient status explicit | NOT RUN |
| Password prerequisite | Wrong password or absent/expired challenge cannot use the code | NOT RUN |
| Same-account binding | Another account's valid password challenge cannot use the code | NOT RUN |
| Successful recovery | Standard cookie/body contract; durable reference and used event; no secret in evidence | NOT RUN |
| Device tracking | Successful recovery/TOTP/ordinary recovery/Google/invitation session records the same device as `fu_did`; preserve cookie security attributes | NOT RUN |
| Failed recovery device tracking | Invalid factor or mandatory-audit failure creates no session or successful device record | NOT RUN |
| Single use and concurrency | Replay fails; concurrent requests yield at most one successful use/session | NOT RUN |
| Expiry | Code denied at and after its exclusive 15-minute expiry; fresh challenge cannot extend it | NOT RUN |
| Reissuance | Earlier outstanding code denied; latest code works once | NOT RUN |
| Account change before use | Deactivation/deletion/role change prevents use | NOT RUN |
| Purpose isolation | Emergency code cannot disable TOTP, regenerate ordinary codes or authorize another operation | NOT RUN |
| Compatibility | Normal email/TOTP/ordinary recovery, refresh/logout, prior sessions and legacy recovery command retain behavior | NOT RUN |
| Mandatory-evidence fault | No session before consumed code and used event commit; permitted failure injection only | NOT RUN |
| Enabled mail-intent fault | Dormant producer retains atomicity, covered by automated tests | AC3 DEFERRED — NOT RUN |
| Post-commit response failure | Code remains spent and evidence remains; reissue instead of resurrecting | NOT RUN |
| Kafka outage/recovery | SQL evidence persists; existing outbox retries/parking and stable event ID observed | NOT RUN |
| Recipient selection | Only other ACTIVE, non-deleted ADMINs with usable mailboxes included; audit exposes IDs only | NOT RUN |
| Default-off gate | USED mandatory; DELIVERY_DISABLED and no emergency mail intents when recipients exist | NOT RUN |
| Enabled producer | Future compatible consumer/catalog/template and idempotency evidence required; do not activate in this iteration | AC3 DEFERRED — NOT RUN |
| Notifications acceptance/delivery | Dedicated agreed contract and delivery acceptance remain outstanding | AC3 DEFERRED — NOT RUN |

**Acceptance record:** #9382 remains pending. Automated tests and this prepared
checklist are implementation evidence, not independent execution or acceptance.
