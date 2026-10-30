# Session revocation integrity, protocol v1

## Security contract

`users.auth_epoch` is a monotonic SQL authority fence. Claims and epoch come
from the same user-row snapshot. Every person-session issuer, including support,
stores that epoch in the existing per-SID Redis JSON. Refresh preserves it;
it never upgrades an existing SID to the current epoch. Before issuance, SQL
authority is checked with a JDBC `SELECT ... FOR UPDATE` current read, bypassing
the caller's persistence context and repeatable-read snapshot. `REQUIRED` joins
the caller's connection; the row lock serializes issuance against revocation
until commit. Standalone admission uses its own short transaction.

Global revocation flushes the authority change, increments the epoch atomically,
and writes `SessionAuthorityRevoked.v1` into the existing outbox in the SAME SQL
transaction. Rollback removes both changes. Password change/reset, account/role
changes, terms revocation and organization suspension use that common path.
Trusted-device records also carry the snapshot epoch: old trust cannot bypass
2FA after global revocation. Existing Redis records without `epoch` decode as 0.

Password challenges keep their original owner key and add a TTL-bounded
`desafio-autoridad:v1:<namespace>:<challengeId>` companion containing version,
owner, namespace and the epoch of the password row actually checked. Resend
preserves that binding. Missing, expired, malformed and pre-binding challenges
require a fresh login; they never acquire the current epoch. OTP, TOTP, recovery
and emergency completion check the bound epoch before issuing, and issuance
checks it again against the claims snapshot and final SID fence. Emergency code
consumption remains outside the issuance transaction: a concurrent revocation
can burn a one-use emergency code but cannot grant it newer authority.

`GET /internal/session-admission/v1/{userId}/{sid}` returns
`{"version":1,"active":true|false}` after checking exact SID existence, family
revocation and current committed SQL epoch. It is outside `/api/**` and uses the
existing private-network trust boundary. Do not publish Users ports or route
this endpoint publicly. Redis/SQL failure produces a non-success response and
Gateway must deny admission with 503. No positive acceptance cache is valid.
Already admitted requests and established streams are not retroactively cancelled.

## Refresh families

`refresh-family:v1:{familyId}` binds immutable `userId`, `sid`, `expiresAt`.
Redis TIME and Lua serialize refresh writes and family revocation. The absolute
horizon never decreases; lowering the dynamic refresh lifetime cannot shorten a
previously issued token's protection. First-seen/legacy families conservatively
retain 30 days, the current catalogue maximum. Repeated revocation cannot shorten
an existing tombstone. There are no immortal metadata/tombstone keys.

Unequivocal reuse creates the tombstone and removes only the server-bound SID
whose family matches. The existing lost-response grace branch is preserved.
Legacy families without binding are rejected by admission's family-marker check.
Rotation markers retain at least the consumed token's remaining lifetime.
These multi-key scripts require the existing standalone Redis deployment;
Redis Cluster would require a coordinated key/hash-slot redesign.

## Durable delivery

The reserved destination `local.session-revocation.v1` is handled locally by
`OutboxEventPublisher`, never sent to Kafka. Payload:

```json
{"version":1,"userId":"00000000-0000-0000-0000-000000000001","epoch":1}
```

Existing outbox leases, retries, metrics, parking and operator redrive apply.
Cleanup deletes only records with `session.epoch < event.epoch`; duplicate,
delayed and out-of-order delivery preserves newer sessions. Index cleanup is
maintenance, not authorization. Missing index members and late stale writes
remain denied by SQL and expire naturally. Old refresh/trust records need not
be scanned: their old epoch cannot obtain new authority.

Monitor pending age, attempts, parked rows and `OUTBOX_PUBLISH_FAILED` through
the existing parked-event runbook. Default poll cadence is three seconds, but
cleanup has no bounded completion time during outages; admission protection is
independent of delivery. Do not report a fixed cleanup SLA while infrastructure
is unavailable.

## Coordinated deployment and rollback

1. Quiesce person admission/authentication and authority writes. Disable every
   outbox poller with existing `users.outbox.poller-enabled=false`.
2. Apply additive V211 (both `users` and `users_audit` columns). V210 now belongs
   to the organization Git permissions migration on develop. Do not edit
   historical migrations. Upgrade ALL Users writers/readers and pollers before
   producing a local destination: an old poller cannot understand it.
3. Resume upgraded pollers; verify retries/parking. Upgrade ALL Gateway nodes
   to v1 admission. Gateway defaults to discovery ID `users-service`, timeout
   `PT2S`; its positive Redis cache is no longer in the admission path.
4. Reopen traffic after a synthetic committed revocation is denied on the next
   request and healthy new sessions remain usable. Mixed old writers/Gateways
   do not establish these guarantees.

Preserve epoch columns, audit data, family markers and outbox on rollback.
Rollback to a pre-fence Gateway/Users requires quiescence and invalidation of
outstanding person credentials before reopening; otherwise it restores the bug.
Prefer rolling forward with v1-compatible binaries. No JWT/cookie migration,
Kafka schema change, Compose or frontend change is required.

The uncached SQL check adds a Users call and database read per person admission.
Issuance never acquires a nested authority connection. Current reads hold an
exclusive account-row lock until their transaction ends, so same-account
issuance/revocation/admission may queue. Keep issuance transactions short and
measure lock waits, pool utilization, admission latency and 503 rates before rollout.
Timeout/connection exhaustion must deny requests rather than fall back to Redis.

## Executable evidence

* `RefreshRevocationIntegrityIT`: real Redis, 30-to-1-day horizon, controlled
  day-eight TTL aging, concurrency, owner binding and legitimate grace.
* `SessionAuthorityIntegrityIT`: real MySQL/Redis, late issuer latch, rollback,
  repeated/reordered revocation, actual infrastructure outages, leased retry
  and crash-after-commit recovery without Kafka.
* `OutboxEventPublisherTest`, `TrustedDeviceServiceTest`, `PasswordResetIT`:
  dispatch/acknowledgement, old trust and password-flow regression coverage.
* `SessionRevocationFlowIT`: actual issuance/reuse and legitimate retries through
   the private admission endpoint with the full HTTP security chain.
* `ChallengeAuthorityIT`: password-proof revocation across factors/namespaces,
  resend/legacy handling, a password-read barrier and two concurrent issuers
  using a two-connection Hikari pool.

Run the repository's `mvn verify`; existing unrelated quality/test failures must
be reported, not disabled in configuration. Targeted diagnostic runs can select
these suites explicitly when investigating the existing baseline failures.
