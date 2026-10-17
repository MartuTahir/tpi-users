# Organization scope on Users events

Users adds `organization_id` to its Kafka envelope and keeps
`event_version: 1`. Local account and organization-scoped records use the
organization read from their persisted source row; platform account events
carry JSON `null`. Invitation events sourced from Courses use the trusted
`users.organizations.course-origin-organization-id` configuration while that
external contract still omits an organization identifier. Trace correlation
stays in Kafka message headers. Organization lifecycle event types are
reserved for O4a/O4b and are not published yet.

The readers need to coordinate this additive envelope field before rollout:

| Topic | Current readers to coordinate | Compatibility point |
|---|---|---|
| `users.events` | Courses and Notifications read and validate the event version. | Keep version 1; readers should ignore the additional `organization_id` field until they use it. |
| `identity.audit.events` | Notifications has an identity audit listener. | Keep version 1 and accept `organization_id` as an envelope field. |
| `notifications.events` | Notifications reads and rejects unsupported versions. | Keep version 1; no payload schema or event version changes are part of this work. |

Users writes serialized envelopes and correlation metadata to its existing
transactional outbox. The dispatcher forwards `traceparent` and
`X-Request-Id` as Kafka headers; neither value is copied into the event
envelope. This change does not publish the draft Courses contract or alter
existing event payloads.
