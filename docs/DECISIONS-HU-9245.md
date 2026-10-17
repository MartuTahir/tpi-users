# HU-9245: administrator emergency second factor

## Agreed technical decisions (#9380)

An authorized installation operator independently verifies the identity of an
existing, ACTIVE, non-deleted ADMIN, including the last ADMIN. A separate,
interactive CLI validates the existing `users.breakglass.secret-hash` secret and
reveals one emergency code once. The existing account-creation recovery command
keeps its current meaning and behavior.

The code expires exactly 15 minutes after issuance, using the server Clock.
Only its purpose-separated, account-bound HMAC is persisted. Reissuance retires
all outstanding emergency codes. This storage is separate from ordinary TOTP
recovery codes. A normal, same-account password login challenge is mandatory;
the emergency code replaces only that challenge's second factor. It grants no
standalone access and cannot manage TOTP or authorize other sensitive operations.

Consumption is single-use under MySQL concurrency. Consumption and its security
event commit together before session creation. Redis and SQL are not a distributed
transaction: a failure can spend a challenge or code without returning a session.
Recovery is a fresh password challenge or operator reissuance, never resurrection.
Existing sessions and TOTP configuration remain in place.

Issuance, consumption and relevant rejection events use the existing Users audit
topic and transactional outbox. Payloads exclude codes, hashes, passwords and
installation secrets. Consumption records other eligible administrator IDs.
A single activation flag, `users.admin-emergency-recovery.notifications-enabled`
(`ADMIN_EMERGENCY_NOTIFICATIONS_ENABLED`), defaults to false. When enabled,
the existing `NotificationEventPublisher` queues one dedicated
`EMAIL_ADMIN_MFA_EMERGENCY_USED` intent per usable recipient mailbox in the same
SQL transaction as consumption and USED evidence. Intent or mandatory audit
failure rolls back the whole SQL operation; broker failure uses existing outbox
retry. Disabled production never prevents mandatory audit or recovery. The existing
`EMAIL_BREAKGLASS_ALERT` describes account creation and must not be repurposed.
Kafka publication is distinct from Notifications acceptance and mail delivery.
Activation requires the dedicated external catalog/template to be deployed;
see the [specification](SPEC-admin-emergency-recovery.md#external-notifications-contract-gap)
for pinned source evidence and the remaining architectural contract limitation.

Public requests without an attributable password challenge, unreadable challenges,
and requests refused by the existing login budget must not create durable outbox
rows. They increment three fixed-cardinality Micrometer counters instead. Admitted,
attributable failures retain independent durable rejection attempts; mandatory
issuance/use events remain transactional. This bounds durable rejection volume by
the existing per-account login budget without an anonymous shared lockout.

## Scope and status

This record captures the user's implementation decisions without a formal approval
workflow. Earlier local investigation/ADR/runbook documents are historical and
preserved. Implementation is Users-only; no SMTP, gateway, frontend, Compose or
Notifications changes. Independent manual acceptance (#9382) remains pending
until another person executes the new validation runbook.
