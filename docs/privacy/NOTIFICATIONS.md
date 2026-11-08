# Notifications of data requests

Implemented by `PrivacyNotifier`, `PrivacyTaskService`, `PrivacyEventPublisher` and `PrivacyDeadlineScanner`.
Tested by `PrivacyNotificationsIT` and `PrivacyEventsPublishedIT`.

## To the person

Each step of the request sends a `DATA_RIGHTS_REQUEST_*` event and a mail:

| Step | Event |
|---|---|
| Filed | `DATA_RIGHTS_REQUEST_RECEIVED` (number and due date) |
| Identity verified | `DATA_RIGHTS_REQUEST_IDENTITY_VERIFIED` |
| Information requested (the legal deadline keeps running) | `DATA_RIGHTS_REQUEST_INFO_REQUESTED` |
| Approved (total or partial) | `DATA_RIGHTS_REQUEST_APPROVED` |
| Rejected | `DATA_RIGHTS_REQUEST_REJECTED` (norm, reason and the remedies: AAIP, habeas data, Law 19.549) |
| Desisted | `DATA_RIGHTS_REQUEST_CANCELLED` |
| Deadline passed (**not** a closure) | `DATA_RIGHTS_REQUEST_EXPIRED` (the person may complain to the AAIP) |
| Reminder | `DATA_RIGHTS_REQUEST_DEADLINE_WARNING` (with `recipient_user_ids`) |

The request stores the platform `locale` (es, en or pt, from `Accept-Language`, without asking) and every notice
carries it. `DATA_RIGHTS_REQUEST_COMPLETED` and `_FAILED` arrive with the orchestrator.

## To the admins

A task is one row plus one row per recipient; the recipients are computed by `ResolverPolicy` and the task
reaches the right admins only (a peer request reaches every super admin except the requester). Types in this
release: `DATA_REQUEST_REVIEW`, `PEER_REVIEW`, `DATA_REQUEST_EXECUTION`, `RESOLVER_UNAVAILABLE`,
`TEMPLATE_SECOND_APPROVAL`. `PRIVACY_TASK_ISSUED` carries ids and codes (no identity); when one admin resolves
it, `PRIVACY_TASK_COMPLETED` (or `_CANCELLED`) tells the others it is closed. **My pending items**:
`GET /admin/privacy/tasks` and `GET /platform/privacy/tasks`, with the open counter, so no admin depends on the
bell.

The deadline scanner runs every ten minutes on one instance (`JobLease`). Past the warning date: reminder. Past the
deadline: the request is flagged overdue (same tier), the resolvers get an **urgent** task, the person is told,
and platform gets only an anonymous governance entry.

## Transport

| Switch | Behaviour |
|---|---|
| `users.privacy.events.publish-enabled=true` | Events are written to the outbox for `privacy.events` in the caller's transaction |
| `false` (default; the topic is not approved yet) | Events wait in `privacy_pending_events` as `PENDING_PUBLICATION` and `PrivacyPendingEventsJob` releases them, in order, when it turns on. None is lost |

Until tpi-notifications consumes `privacy.events`, mails go through `NotificationEventPublisher` with two new
types, `EMAIL_PRIVACY_REQUEST_UPDATE` and `EMAIL_PRIVACY_TASK_NOTICE`; tpi-notifications needs minimal templates
for them. Admin mails carry no identity.

Nothing sent ever contains a name, e-mail or student number: only ids, codes and counts.
