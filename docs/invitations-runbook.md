# Invitations runbook

Operational guide for the bulk course-invitation flow (`tema-01-users-service`).
It covers what can go wrong, how to see it and what to do. The shared contract
lives in `docs/KAFKA-EVENT-CONTRACTS.md`; the endpoints are public under
`/api/users/public/invitations/**` except the administrative revocation.

## What lives where

| State | Place | TTL |
|---|---|---|
| Magic-link token | Redis `invit:token:{sha256}` | `linkTtlSeconds` from Cursos, clamped to 1 h – 720 h |
| Live-token index | Redis `invit:index:{courseCohortId}:{email}` | same as the token |
| Wrong-code counter | Redis `invit:attempts:{courseCohortId}:{email}` | `users.invitations.attempts-ttl` (30 days) |
| Cohort revocation set | Redis `invit:cohort:{courseCohortId}` | `users.invitations.max-link-ttl`, renewed on issue |
| 6-digit code | Redis `invit:otp:{sha256}` | `users.otp.activation-ttl` (30 min) |
| Accounts | MySQL `users` | forever (logical deletion only) |
| Events | MySQL `outbox_events` → Kafka | poller marks `PUBLISHED`; `FAILED` after 20 attempts |

The plaintext token is embedded in the E4 mail request: it remains in
`outbox_events` until purge and is copied to `notifications.events`, retry
topics and the DLT. Redis stores only its SHA-256, audit events store no token,
and no log line may contain a token, an e-mail or a link.

## Mail requests on the wire

`notifications.events` travels **snake_case** (`event_id`, `event_type`,
`payload.correlation_id`): tpi-notifications reads the topic with Jackson
`SNAKE_CASE` and dead-letters an envelope whose `event_id` does not bind. The
mail requests are serialized by a dedicated mapper in
`NotificationEventPublisher`; the Cursos events on `users.events` (E2/E3) stay
camelCase. If mails stop arriving, look at `mail.events.dlt` for an envelope
with camelCase keys: that is the signature of a producer that bypassed this
publisher.

## Frontend base of the links

The `enlace` of E4 and the activation/reset links are built from
`users.front-url`. The property reads **`USERS_FRONT_URL`** first, falls back to
the legacy `FRONT_URL` and finally to `https://app.tpi.utn.frc`.
`tpi-system-compose` injects `USERS_FRONT_URL` (`config/users-service.env`,
`.env.example`), not `FRONT_URL`: a link that points at the wrong host means
checking that variable in the deployment before touching any code.

## Invitation peek response

`POST /api/users/public/invitations/peek` reads a link without consuming it and
re-classifies the account for the current screen. Its `200` response includes
the cohort that owns the invitation as `course_cohort_id`, alongside the
existing fields:

```json
{
  "kind": "NEW",
  "email": "ana@utn.edu.ar",
  "course_name": "Programacion IV",
  "course_cohort_id": "11111111-2222-3333-4444-555555555555",
  "next_step": "REGISTER"
}
```

`kind` and `next_step` reflect the account's current state; `course_cohort_id`
continues to identify the cohort the invitation belongs to.

## Revoke a leaked or wrong link

`DELETE /api/users/invitations` (ADMIN session required), idempotent, always 204:

```bash
# One address of one cohort
curl -X DELETE -b "fu_at=<token>" \
  "http://localhost:3000/api/users/invitations?course_cohort_id=<cohort>&email=ana@frc.utn.edu.ar"

# Every live link of a cohort
curl -X DELETE -b "fu_at=<token>" \
  "http://localhost:3000/api/users/invitations?course_cohort_id=<cohort>"
```

Both write `INVITATION_TOKEN_REVOKED` to `identity.audit.events` BEFORE touching
Redis. A revoked link answers the same 404 `invalid-invitation` as an unknown
one. Repeating the call is safe.

## A link leaked outside the mailbox

1. Revoke the pair (or the cohort) as above.
2. Ask Cursos to resend the invitation (`resend:true`): Usuarios issues a new
   token and invalidates the old index. The wrong-code counter is NOT cleared:
   the budget belongs to the (cohort, e-mail) pair and survives every resend
   (contract rule 2). Only a successful redeem or the counter's own TTL clears
   it.
3. Check `identity.audit.events` for `INVITATION_TOKEN_ISSUED` (the new link)
   and `INVITATION_TOKEN_REVOKED`. If a session was already issued,
   `INVITATION_SESSION_ISSUED` says which account and when; if it looks
   fraudulent, deactivate the account through the admin API — that closes its
   session (DEC-22).

## Two simultaneous resends

Rotating a link is several Redis commands, not one atomic step: it consumes
the old index and then writes the new token, index and cohort-set member.
Events of one cohort share a partition and a single consumer processes them,
so the only window is a rebalance that briefly leaves two consumers reading
that partition. After writing, each process re-reads the index and, when
another process already wrote its own hash, deletes its token and answers with
the winner's state, so only one mail is queued.

The window is narrowed, not closed: in the worst interleaving both tokens can
be live while only one is indexed, and the unindexed one still passes `peek`
and `redeem` until it expires. If an incident points there, do not try to fix
Redis by hand: revoke the pair (or the cohort) as above and ask Cursos for a
new `resend:true`.

## Outbox rows stuck or `FAILED`

```sql
SELECT destination_topic, event_type, status, attempts, next_attempt_at, created_at
FROM outbox_events
WHERE status <> 'PUBLISHED'
ORDER BY created_at;
```

- `PENDING` with a recent `next_attempt_at`: the poller is retrying; a broker
  outage defers one polling delay per attempt.
- `FAILED` (20 failed attempts): fix the broker/topic, then requeue:
  `UPDATE outbox_events SET status='PENDING', attempts=0, next_attempt_at=NULL WHERE outbox_id=...`.
  Order is per message key: a held key blocks its newer rows.
- `FAILED` on an E4 mail means that invitation has no delivered link; after
  requeueing, verify the row becomes `PUBLISHED`, or ask for a `resend:true`.

## Panel rows stuck in QUEUED / "sin confirmación"

The panel belongs to Cursos, and both services consume the same E5
(`MAIL_DELIVERY_RESULT`). Usuarios records the result on the invitation token to
close the loop, but does not rebuild the panel from it. A row still `QUEUED`
means one of:

- Notifications never published an E5 for the E4: check that the mail row is
  `PUBLISHED` in `outbox_events` (see above). The pending part is then on the
  Notifications side.
- Usuarios discarded the result. `GET` the token in Redis by the SHA-256 of the
  link and look at `deliveryStatus`. It stays `QUEUED` when the mail index
  (`invit:mail:{mailEventId}`) is gone: the E4 id never reached this service, or
  the link was already rotated, redeemed, revoked or expired. The panel and the
  token disagreeing points to the Cursos consumer.

Expired is not a status: it is derived from `expiresAt`, and a result that
arrives after it is dropped.

The `invit:mail:{mailEventId}` index is deleted with the link: redeeming,
revoking or rotating drops it in the same flow, so a missing index on a dead
link is expected and not a leak. The index is also written only after the token
accepted the mail id, so a link revoked while its mail was being queued leaves
no index at all. A result that finds the token consumed or revoked between its
read and its write cannot recreate it: the write is a compare-and-set. If that
race repeats five times the listener logs `INVITATION_DELIVERY_CONTENDED` and
throws `InvitationDeliveryContendedException`; the claim rolls back and Kafka
redelivers, so the result is applied on the next attempt. A handful of those
lines during a burst of redemptions is normal; a sustained stream is not and
points to a hot link being rewritten constantly.

A result for a mail this service never queued (another service's mail on the
shared topic) is ignored before the claim: `processed_events` does not grow with
it, and `MAIL_DELIVERY_RESULT_FOREIGN` at debug level is the expected line.

If a result still ends in `notifications.events.DLT` (poison, or every retry
lost the compare-and-set), republish it from the DLT after the hot link has
settled: the claim was rolled back, so the replay applies the result exactly
once. Never edit the payload; `mail_event_id` is the join.

A `BOUNCED` or `FAILED` result is applied even when the relay's `occurred_at`
is a few seconds behind the previous one; the stored `deliveryUpdatedAt` never
moves back. Do not read that as a clock bug.

## Courses does not answer the roster check

`redeem` answers `503 course-unavailable` and consumes nothing: neither the
token nor a code attempt. The student can retry. Repeated 503s point to the
gateway/Courses path (`users.courses.*`), not to Usuarios.

Student registration and pending-course reconciliation send the trusted account
organization as the `organization_id` query parameter on the Courses roster
lookup. Courses requires this scope for service callers; an older Courses build
that ignores the extra parameter remains compatible.

## TTL review

Cursos decides the link lifetime per cohort. The shared contract sets a default
of 168 h, while the dependent Courses change was reported with a 72 h default;
verify the deployed value before enabling invitations. Usuarios only clamps it
to `[1 h, users.invitations.max-link-ttl]`. If invitations are being clicked
after they expire, raise the cohort setting in the panel; if the window is too
wide for a leaked roster, lower it and revoke.

## Existing-account login risk

For an `ACTIVE` student, redeeming an `EXISTING` invitation link opens a session
without asking for the account password or 2FA. The link is a single-use
mailbox credential for this flow, so access to the mailbox is the proof of
identity during its TTL. Each issued session is recorded in the identity audit
outbox and triggers `EMAIL_LOGIN_NOTICE`; revoke a link immediately if it may
have escaped the mailbox.

## Secret retention

The `enlace` variable (the magic link) travels in `outbox_events`, in
`notifications.events`, in Notifications' retry topics and in its DLT. Nothing
in Usuarios logs it, but retention has to stay bounded on those topics: purging
the dispatched outbox rows and short retry/DLT retention are the mitigations
agreed in the shared contract (rule 5). Treat `mail.events.dlt` as secret
material.

**Production readiness follow-up (not implemented in this change).** Usuarios does not purge
`PUBLISHED` rows of `outbox_events` yet, and the bounded retention of
`notifications.events`, its retry lanes and `mail.events.dlt` is not configured
here either. The outbox is shared infrastructure, so retention needs agreement
with its owner and the Notifications team. Configure bounded retention before
production enablement; until then, treat any `outbox_events.payload` row and any
copy of `mail.events.dlt` as live secret material. A link stops working only
when revoked or expired (at most `max-link-ttl`, 30 days).

## Useful Redis keys (read-only, never paste values into tickets)

```bash
redis-cli --scan --pattern 'invit:token:*'        # live links, hashed
redis-cli --scan --pattern 'invit:cohort:*'       # revocable sets per cohort
redis-cli TTL 'invit:index:<cohort>:<email>'      # remaining link lifetime
```

Never copy a full value: `invit:token:` holds the link state and
`invit:otp:` would reveal a login code. Revoking through the endpoint (which
audits) is always preferable to deleting keys by hand.

## Staff invitation flow

Staff invitations are stored in MySQL in `staff_invitations`; MySQL is the
source of truth for token status, generation, and expiry. The token column holds
only a 43-character SHA-256 Base64url hash. The link token is sent only as the
`enlace` variable in the transactional invitation mail request. The six-digit
mailbox code and staged registration hash are held in Redis with the configured
OTP and invitation TTLs:

| State | Place | Key / retention |
|---|---|---|
| Invitation state and token hash | MySQL `staff_invitations` | Retained as audit history; revoke/expire changes state |
| Mailbox OTP | Redis | `invit:staff:otp:{whitelistEntryId}`, `users.otp.activation-ttl` |
| Staged names, terms, and password hash | Redis | `invit:staff:stage:{invitationId}`, staff invitation TTL |

Peek, registration, OTP verification, and OTP resend are public POST routes
under `/api/users/public/staff-invitations/**`. A successful OTP verification
activates the account and returns the user to ordinary login; it creates no
session. The normal login 2FA and account gates still apply. Invalid, expired,
consumed, revoked, or otherwise unusable links answer the same
`invalid-invitation` problem response.

To revoke an individual staff invitation, use
`DELETE /api/users/staff-invitations/{id}`. A whitelist removal also revokes
its live invitation in the same transaction. The endpoint applies the same
ADMIN/GESTOR hierarchy as whitelist removal; a GESTOR cannot see, revoke, or
remove an ADMIN entry. Cache cleanup runs after the MySQL transaction commits.

To reissue an expired invitation link, use
`POST /api/users/staff-invitations/{id}/resend`. Resending rotates the token hash
and increments the generation on the same row. The invitation id and OTP
attempt lineage remain stable. Do not include a raw token, OTP, email, or link
in log messages or support tickets. Staged registration data is never written
to the audit table; the token hash and password hash are excluded from audit.

Wait about four seconds after a successful login before using the session at the
gateway; its session cache may still hold the previous session id during that
window. A correct invitation flow does not bypass the ordinary login or the
mandatory login 2FA.
