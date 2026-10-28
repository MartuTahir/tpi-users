# Organization scope on Users events

Users adds `organization_id` to its Kafka envelope and keeps
`event_version: 1`. Local account and organization-scoped records use the
organization read from their persisted source row; platform account events
carry JSON `null`. For the Courses roster HTTP call, Users no longer sends an
uncontracted `organization_id` parameter. A response organization is authoritative;
when Courses omits it, `users.organizations.course-origin-organization-id` is a
temporary compatibility origin only for requests to that same configured
organization (currently TUP). Missing origin for any other requested
organization is rejected. Remove this property after Courses returns its
persisted organization for every roster lookup.

Course invitation events reconcile `organization_id` from the Kafka envelope
and payload and reject a mismatch before idempotency is claimed. If both are
absent, the same temporary TUP-only source applies; an explicit but unknown or
inactive organization is retried and dead-lettered. Course activation events
require an envelope organization and match it to the account before claiming
idempotency or changing state. No activation event is global, so none permits a
null organization. Trace correlation stays in Kafka message headers.
Organization lifecycle events are emitted by the O4a/O4b platform endpoints to
`users.events` with `event_version: 1`: `ORGANIZATION_CREATED`,
`ORGANIZATION_SUSPENDED`, and `ORGANIZATION_REACTIVATED`. Their proposed payloads
are documented in `PLATFORM-API.md`; the event owner has been sent the proposal
for contract agreement. Treat these payload shapes as proposals until that
agreement is recorded.

Invitation token state stores its resolved organization, and a cohort-origin
Redis entry retains that same source through the maximum link lifetime. This
lets repeated revocation requests audit with the cohort's persisted source
after live token entries have been removed.

The readers need to coordinate this additive envelope field before rollout:

| Topic | Current readers to coordinate | Compatibility point |
|---|---|---|
| `users.events` | Courses and Notifications read and validate the event version. | Keep version 1; readers should ignore the additional `organization_id` field until they use it. |
| `identity.audit.events` | Notifications has an identity audit listener. | Keep version 1 and accept `organization_id` as an envelope field. |
| `notifications.events` | Notifications reads and rejects unsupported versions. | Keep version 1; no payload schema or event version changes are part of this work. |

Users writes serialized envelopes and correlation metadata to its existing
transactional outbox. The dispatcher forwards `traceparent` and
`X-Request-Id` as Kafka headers; neither value is copied into the event
envelope. Both Users Kafka consumers validate and restore those headers for the
duration of processing, then clear their MDC values. If incoming context is
absent or malformed, Users creates its own valid context before writing derived
events. This change does not publish the draft Courses contract or alter
existing event payloads.
