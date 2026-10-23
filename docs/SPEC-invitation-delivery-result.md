# Invitation delivery-result specification

**Component:** `users-service` (`users` module)
**Status:** implemented by `feature/9812-invitation-delivery-result`
**Scope:** how Users learns that an invitation mail was delivered, refused or bounced, and where that state lives

This addendum records the decisions behind user story #9774 and tasks
`#9812`, `#12210`, `#12211` and `#12212`. It covers **course invitation mails
(E4)** only; every other mail this service requests is out of scope.

## 1. Problem and objective

`EMAIL_COURSE_INVITATION_*` requests (E4) are written to the outbox, published
to `notifications.events` and rendered by the Notifications service, which
hands them to the mail provider. Until now Users could say that the request
was **published**, but not whether the provider accepted it, rejected it or
reported a bounce. The invitation link, however, is a single-use mailbox
credential owned by this service: knowing that the mailbox never received it
changes what support has to do.

The implemented behaviour must:

- consume the delivery result Notifications already publishes;
- keep the result next to the invitation it belongs to;
- apply a result at most once, even under Kafka redelivery;
- park a result it cannot apply, instead of retrying forever; and
- never make delivery state authoritative over the link itself: a `FAILED` or
  `BOUNCED` mail does **not** revoke a link that may still be valid.

## 2. Channel decision

Kafka, not HTTP.

The mail provider calls the **Notifications** service
(`POST /api/private/mailing/bounces`, restricted to the `MS` role and guarded by
its own token filter). Notifications owns the provider contract, maps the
report to `PENDING`, `RETRYING`, `SENT`, `FAILED` or `BOUNCED`, and publishes
`MAIL_DELIVERY_RESULT` (E5) on `notifications.events`. Users does not expose a
webhook, does not accept provider callbacks and does not talk to the provider.

This keeps the existing boundary: Users publishes mail requests, Notifications
owns templates and delivery, and neither service reads the other's database.

## 3. Consumed contract

| Item | Value |
|---|---|
| Topic | `notifications.events` (`users.kafka.topics.notifications-events`) |
| Event type | `users.kafka.mail-delivery.event-type` (default `MAIL_DELIVERY_RESULT`) |
| Version | `users.kafka.mail-delivery.event-version` (default `1`) |
| Producer | `users.kafka.mail-delivery.producer` (default `tema-11-social-notifications`) |
| Wire | **snake_case**, the topic's own naming strategy |
| Consumer group | `users-service-invitation-delivery` |
| Message key | chosen by Notifications; this service does not rely on it |

The type, version and producer are configuration, not constants in the code: a
coordinated contract bump is a property change, and the value claimed in
`processed_events` is the one the listener actually matched.

Payload fields read by this service:

| Field | Type | Use |
|---|---|---|
| `payload.mail_event_id` | string UUID | the `event_id` of the E4 request this result belongs to; the join key |
| `payload.correlation_id` | string UUID, nullable | the `roster_entry_id` Users sent in E4; informational, not used as the join key |
| `payload.recipient` | string email | checked against the token state; a mismatch is discarded, not dead-lettered |
| `payload.status` | string | `SENT`, `FAILED` or `BOUNCED` |
| `payload.reason` | string, nullable | provider reason, stored for support |
| `payload.occurred_at` | string ISO-8601 | when the provider reported it |

`PENDING` and `RETRYING` are internal to Notifications and are never
published. A result is published only once per mail and status
(`MailLog.claimResultPublication`), but this service still deduplicates by
`event_id` because the broker is at-least-once.

The envelope is read with the dedicated snake_case mapper. The service-wide
Jackson naming strategy stays untouched, because the Cursos (E1/E2/E3) and
audit contracts are camelCase.

## 4. State model

The delivery state lives inside the invitation token state in Redis, next to
the link it describes. The three delivery fields are **additive** and the
format version stays **1**:

| Field | Notes |
|---|---|
| `deliveryStatus` | `QUEUED`, `SENT`, `FAILED` or `BOUNCED` |
| `deliveryUpdatedAt` | `occurred_at` of the last applied result, null while queued |
| `deliveryReason` | provider reason of the last applied result, nullable, capped at 200 characters |
| `mailEventId` | `event_id` of the E4 mail the link was sent in, so deleting the link also drops its index |

Keeping the version is deliberate. The new fields are optional on read and
only written when a result is applied, so a pod running the previous build
keeps reading the value during a rolling deploy instead of failing to parse it.
Version 2 values are still accepted on read (`MAX_READABLE_VERSION`), so
rolling back after a future bump does not strand links.

The mail id lives in the state only so the index can be dropped when the link
dies; the join itself is still the index:

```
invit:mail:{mailEventId} -> sha256(token)      TTL = the link TTL
```

It is written in the same transaction that queues E4 and is removed on
rollback, like the token itself (DEC-47). It is written **only after** the token
accepted the mail id: if the link was revoked or rotated while the mail was
being queued, the index is not created, so nothing is left pointing at a link
that no longer exists. If the link was sent twice, the previous index is
dropped, so the old mail cannot overwrite the delivery state of the new one.
When a link is rotated, redeemed or revoked the token disappears, and the index
is deleted with it (`consumeState` and `deleteLink` remove the token with one
`GETDEL` and drop the index from the state it returned). A late result for the
old mail therefore resolves to nothing and is ignored, and no `invit:mail:` key
is left behind to expire on its own.

### 4.1 Transitions

Transitions are monotonic and mirror the Cursos consumer, so both services
tell the same story:

| From | Allowed to |
|---|---|
| `QUEUED` | `SENT`, `FAILED`, `BOUNCED` |
| `SENT` | `FAILED`, `BOUNCED` |
| `FAILED` | `BOUNCED` |
| `BOUNCED` | terminal |

A result whose `occurred_at` is older than the last applied one is **still
applied**: the provider's clock is not a control-flow input. Only the stored
stamp is monotonic (`max(stored, occurred_at)`), so a real `BOUNCED` reported
with a clock a few seconds behind is not silently dropped, and the state never
rewinds.

Any other transition, or a result for a token that no longer exists, is
**discarded**, not dead-lettered: a redelivery, a late result after rotation or
a provider out-of-order report are all normal.

The write is a compare-and-set (`GET == expected ? SET ... KEEPTTL : 0` in one
Lua script), never a save. A link redeemed, revoked or rotated between the read
and the write makes the compare-and-set fail instead of recreating the key, so
a single-use link cannot come back from the dead. Losing the race is retried up
to five times against the fresh value. If all five lose, the listener throws
`InvitationDeliveryContendedException`, which is **retryable, not poison**: the
claim is rolled back and Kafka redelivers, so the result is applied on the next
attempt. The shared handler gives it three retries two seconds apart; a result
that loses every one of them ends in `notifications.events.DLT` and has to be
republished (see the runbook).

A result whose `mailEventId` differs from the one the link state recorded is
**ignored**: the link was sent again and the result belongs to the older mail.

`BOUNCED` does not revoke the link. The address may be wrong while the link
is still the student's credential; revocation stays an explicit ADMIN action.

### 4.2 Expiry is derived, never an event

The provider has no `EXPIRED` status and Notifications never publishes one.
The link's own `expiresAt` is the only source of truth: once it passes, the
token key is gone and `peek`/`redeem` answer exactly as they do for any
unknown token. Delivery state can therefore never be `EXPIRED`, and the enum
has no such value. The consumer reports `EXPIRED` as an **outcome** when a
state is still readable but its expiry already passed (clock skew); it writes
nothing.

## 5. Mapping to the state the user sees

The GESTOR panel belongs to **Cursos**, which already consumes E5 and keeps its
own `InvitationStatus`. Users does not expose delivery state over HTTP and does
not add a second panel contract. The mapping is:

| Users | Cursos |
|---|---|
| `QUEUED` | `PENDING_SEND` / `QUEUED` |
| `SENT` | `SENT` |
| `FAILED` | `FAILED` |
| `BOUNCED` | `BOUNCED` |
| derived `EXPIRED` | expired link (`linkExpiresAt` in the past) |

Users keeps its copy for support and for future resend decisions; a divergence
between the two services is a bug, not a feature.

## 6. Idempotency, retries and dead letters

- The E5 `event_id` is claimed in `processed_events` (type
  `MAIL_DELIVERY_RESULT`) before touching Redis. A duplicate claim is a no-op
  and changes neither the token nor the audit trail.
- The claim happens only for results this service can apply: the mail index is
  checked first (`knowsMail`), so a result for a mail another service queued is
  ignored at debug level and never grows `processed_events`. The topic is
  shared, and claiming every mail result would turn it into our table.
- The claim is a MySQL insert committed with the listener transaction. The
  Redis write is **not** part of that transaction: if the transaction fails
  after the write, the claim rolls back and the retry re-applies the same
  result, which the ladder treats as a no-op. A Redis failure before the commit
  rolls the claim back, so no result is lost.
- A wrong producer or a payload that cannot be read for **our** event type is
  poison: it skips the retry budget and goes straight to
  `notifications.events.DLT`.
- The envelope helpers (`event_id`, `event_type`, `event_version`, `producer`,
  `payload`) live in `shared/events/KafkaEnvelope`, shared by the E1 and E5
  listeners so the two parsers cannot drift.
- An unsupported version is ignored with a log, like E1 does: a future contract
  is not this service's poison to park, and a version bump is coordinated
  before it is published.
- Another event type, or a record that is not JSON at all, cannot be attributed
  to this contract and is ignored with a log. The topic is shared; the poison
  decision for each contract belongs to its owner.
- Retry budget: 3 retries, fixed 2 s wait, then `<topic>.DLT` via the shared
  `KafkaConfig` error handler.

### 6.1 Audit trail

Applying a result leaves two durable traces: the `processed_events` row that
makes the delivery at-most-once, and the status, timestamp and reason on the
token. No new `identity.audit.events` type is published: the identity audit
contract is agreed with its consumers, and Cursos already records the same
result on its panel. A duplicate therefore duplicates neither the claim nor the
state mutation.

## 7. Scope and limitations

- Only E4 course invitations carry `correlation_id` and are tracked. OTP and
  account mails have no correlation and are not joined to any delivery state.
- Staff invitations are out of scope: their mail does not carry a correlation
  id yet. Extending them later needs the same index and state, not a new
  consumer.
- Links issued before this change have no `invit:mail:` index. Their results
  are ignored; the link keeps working normally.
- `SENT` means the provider accepted the message, not that it reached the
  inbox. The document uses "delivered" with that meaning, as the user story
  does.
- The `reason` field is stored for support and never parsed for control flow.

## 8. Tests that pin this contract

- Transition matrix, the provider-clock rule and the non-rewinding stamp
  (`InvitationDeliveryTransitionsTest`).
- Listener filtering, poison decisions and payload validation
  (`MailDeliveryResultListenerTest`).
- Publisher returning the E4 `event_id`, index registration and rollback
  compensation (`InvitationBatchServiceTest`).
- Compare-and-set semantics: lost update, retry against the fresh value, and a
  link consumed between the read and the write never recreated
  (`InvitationTokenServiceTest`).
- The index is written only after the token accepted the mail id, a mail whose
  link died leaves no index, a second send drops the previous index and a result
  for another mail of the same link is ignored (`InvitationTokenServiceTest`).
- A result for a mail this service never queued is not claimed
  (`InvitationDeliveryServiceTest`).
- `SENT`, duplicate redelivery, a `BOUNCED` with a skewed clock, rotation,
  revocation, index cleanup on redeem, and the three races (redeem, revoke,
  rotation winning between read and write) against real MySQL and Redis
  (`InvitationDeliveryResultIT`). The races are deterministic: a spy runs the
  winner right after the listener reads the token.
- The compare-and-set never recreates a deleted key and keeps the TTL it found
  (`InvitationDeliveryResultIT`).
- Poison record reaching `notifications.events.DLT` and ignored records not
  reaching it (`CourseValidationDeadLetterIT`).
