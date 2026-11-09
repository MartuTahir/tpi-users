# Users Service Kafka Event Contracts

This document registers the Kafka contracts owned or consumed by
`tema-01-users-service`. It follows the platform Kafka contract.

**Wire: snake_case.** Envelope and event payload field names use snake_case.
Map keys inside payload values, such as mail template variables, keep their
contracted names.

## Delivery guarantees

Outbox delivery is at least once. A committed event can be delivered more than
once after a send succeeds but its acknowledgement is not recorded, so
consumers must deduplicate by the stable `event_id` carried by the event.

## Domain: Users

- Topic: `users.events`
- Message Key: `userId`
- Justification: all events concerning the same user must preserve their
  relative order, while different users can be distributed across partitions.
- The Message Key is outside the JSON value.
- Every event still has its own unique `event_id`.

### STUDENT_REGISTERED

- Description: published after a student verifies their email. At that point
  this service asks Courses over HTTP (`GET roster-membership`) whether the
  email is on the roster: a student on it is already `ACTIVE`, anyone else is
  `PENDING_COURSE`. The event is published in both cases, because it is what
  makes Courses create the enrollment.
- Event Type: `STUDENT_REGISTERED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: Courses service
- Payload fields:
  - `user_id`: string UUID, required. Identifies the student.
  - `student_number`: string, required. Institutional student number.
  - `invitation_code`: string, required. Course invitation code supplied during
    registration.
  - `institutional_email`: string, required. The verified institutional email
    (PII). Courses' roster key: `roster-membership` matches on it, so the
    enrollment consumer can match on the same value.

| Field | Type | Required | Notes |
|---|---|---|---|
| `user_id` | string UUID | yes | Identifies the student. The Kafka Message Key remains `userId`. |
| `student_number` | string | yes | Institutional student number. |
| `invitation_code` | string | yes | Course invitation code supplied at registration. |
| `institutional_email` | string | yes | Verified institutional email (PII). Courses' roster key. |

Example:

```json
{
  "event_id": "550e8400-e29b-41d4-a716-446655440000",
  "event_type": "STUDENT_REGISTERED",
  "event_version": 1,
  "timestamp": "2026-09-11T17:30:25.123Z",
  "producer": "tema-01-users-service",
  "payload": {
    "user_id": "5d1e09d8-98e2-4ee7-b763-3cbf096a503a",
    "student_number": "76543",
    "invitation_code": "PROG4-2026-A1",
    "institutional_email": "ana.perez@frc.utn.edu.ar"
  }
}
```

### COHORT_INVITATIONS_CLASSIFIED

- Description: answer to `COHORT_INVITATIONS_REQUESTED` (E1). One entry per
  roster row of the request, `SKIPPED` rows included. The classification is a
  snapshot: Usuarios re-classifies the account when the link is opened and
  redeemed, so consumers must not treat `kind` as final.
- Event Type: `COHORT_INVITATIONS_CLASSIFIED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: Courses service
- Message Key: `courseCohortId`.
- Payload fields:
  - `batch_id`: string UUID, required. Echoes the E1 batch.
  - `course_cohort_id`: string UUID, required.
  - `entries`: array, required. Per roster row: `roster_entry_id` (UUID),
    `kind` (`NEW`, `EXISTING`, `RESUME`, `SKIPPED`), `reason`
    (`NOT_A_STUDENT`, `DEACTIVATED`, or `null`) and `expires_at` (the REAL
    link expiry, `null` for `SKIPPED`) and `mail_queued` (boolean: `true` when
    a mail request was queued for the entry, so a `MAIL_DELIVERY_RESULT` will
    follow; `false` when a live link was reused and no mail will be sent;
    `null` for `SKIPPED`). Additive: consumers that ignore unknown fields keep
    working.

Example (payload):

```json
{
  "batch_id": "b1a2c3d4-e5f6-47a8-9b0c-1d2e3f4a5b6c",
  "course_cohort_id": "0b6f3c2e-1d4a-4c8e-9f51-7a2d3e4b5c60",
  "entries": [
    {"roster_entry_id": "11111111-2222-3333-4444-555555555555",
     "kind": "EXISTING", "reason": null, "expires_at": "2026-10-13T12:00:05Z",
     "mail_queued": false},
    {"roster_entry_id": "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
     "kind": "SKIPPED", "reason": "NOT_A_STUDENT", "expires_at": null,
     "mail_queued": null}
  ]
}
```

### COHORT_INVITATION_PROGRESS

- Description: one step of one student's invitation. These accounts do NOT
  publish `STUDENT_REGISTERED`: `REDEEMED` is their only enrollment path, and
  Courses reuses `StudentRegistrationEnroller` with idempotency by
  `(course_cohort_id, student_id)`.
- Event Type: `COHORT_INVITATION_PROGRESS`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: Courses service
- Message Key: `courseCohortId`.
- Payload fields:
  - `roster_entry_id`: string UUID, required.
  - `course_cohort_id`: string UUID, required.
  - `step`: `REGISTERED` (OTP verified), `REDEEMED` (code accepted) or
    `LOCKED` (wrong-code budget exhausted).
  - `user_id`: string UUID. Required (non-null) for `REDEEMED`.
  - `occurred_at`: string ISO-8601 UTC, required.

### ACCOUNT_DEACTIVATED


- Description: published when an account is logically deactivated by an ADMIN
  or a GESTOR (`RF-ROL-06`, SPEC §16.3 step 4). The row is never deleted: the
  account moves to `DEACTIVATED` and its session is closed.
- Event Type: `ACCOUNT_DEACTIVATED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none yet. It is published because nobody else reads the
  `users` table: without it, a subsystem holding its own copy of a person keeps
  treating a deactivated account as valid.
- Payload fields:
  - `user_id`: string UUID, required. The deactivated account.
  - `role`: string, required. Its role at the moment of deactivation
    (`STUDENT`, `PROFESSOR`, `GESTOR`, `ADMIN`).
  - `deactivated_by`: string UUID, required. The operator who performed it. This
    is the audit trail, and the only record of who did it.
  - `deactivated_at`: string ISO-8601 UTC, required.

Example:

```json
{
  "event_id": "2f8a1c3e-77b1-4a4f-9a0b-1d2e3f4a5b6c",
  "event_type": "ACCOUNT_DEACTIVATED",
  "event_version": 1,
  "timestamp": "2026-09-18T14:05:02.881Z",
  "producer": "tema-01-users-service",
  "payload": {
    "user_id": "5d1e09d8-98e2-4ee7-b763-3cbf096a503a",
    "role": "STUDENT",
    "deactivated_by": "a1b2c3d4-0000-4444-8888-99aabbccddee",
    "deactivated_at": "2026-09-18T14:05:02.877Z"
  }
}
```

### USER_UPSERTED

- Description: published when a directory-relevant account is created or
  changes, so a subsystem holding its own copy of the directory can overwrite
  it without waiting for a reconciliation. It carries the whole current state.
  Written to the outbox in the same transaction as the change, so it only
  leaves if the change commits.
- Event Type: `USER_UPSERTED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: `tpi-notifications` (local copy of the directory).
- Message key: `user_id`, so events of one user stay ordered.
- Published when:
  - a STUDENT, PROFESSOR or GESTOR account becomes `ACTIVE` (registration,
    staff invitation, course validation, reconciliation or cohort invitation);
  - the role changes;
  - the account is deactivated (`account_status: DEACTIVATED`);
  - the names are overwritten, which only happens when an unverified account
    resumes its registration and is activated in the same step.
- Never published for ADMIN accounts. A role change that makes an account ADMIN
  publishes nothing, so a consumer keeps its previous copy until it reconciles.
- Payload fields:
  - `user_id`: string UUID, required.
  - `first_names`: string, required.
  - `last_names`: string, required.
  - `role`: string, required (`STUDENT`, `PROFESSOR`, `GESTOR`).
  - `account_status`: string, required (`ACTIVE`, `DEACTIVATED`).

Example:

```json
{
  "event_id": "8f3c1a2e-5b0d-4c7e-9a41-2d6f8e1b7c30",
  "event_type": "USER_UPSERTED",
  "event_version": 1,
  "timestamp": "2026-10-22T14:05:00.000Z",
  "producer": "tema-01-users-service",
  "payload": {
    "user_id": "3b7e5d1c-0a92-4f6b-8c13-7e4a9d2f5b68",
    "first_names": "Sofía",
    "last_names": "Gómez",
    "role": "PROFESSOR",
    "account_status": "ACTIVE"
  }
}
```

### PASSWORD_CHANGED

- Description: published when a password change is committed, either by the
  authenticated user or through a password-reset link. Never published for a
  change that fails or rolls back: it is written in the same transaction as the
  new hash.
- Event Type: `PASSWORD_CHANGED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: Notifications service (`tema-11`)
- Payload fields:
  - `user_id`: string UUID, required. The account whose password changed.
  - `changed_at`: string ISO-8601 UTC, required. When the change was committed.
  - `trigger`: string, required. `USER_CHANGE` (the user proved the current
    password) or `PASSWORD_RESET` (set through a reset link).
- The payload never carries the password, its hash, or any link.
- The same payload is also written to `identity.audit.events` (see
  [Identity audit](#domain-identity-audit)) for the audit trail. Consumers of this topic are
  not affected.

Example:

```json
{
  "event_id": "0b8f5c3e-6a3d-4a4e-9f0e-2d1c7b9a8e11",
  "event_type": "PASSWORD_CHANGED",
  "event_version": 1,
  "timestamp": "2026-09-27T14:05:10.123Z",
  "producer": "tema-01-users-service",
  "payload": {
    "user_id": "5d1e09d8-98e2-4ee7-b763-3cbf096a503a",
    "changed_at": "2026-09-27T14:05:10.101Z",
    "trigger": "USER_CHANGE"
  }
}
```

### TOUR_COMPLETED

- Description: published the first time an account records the guided tour as
  completed. Repeated confirmations publish nothing.
- Event Type: `TOUR_COMPLETED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: Notifications service (`tema-11`)
- Payload fields:
  - `user_id`: string UUID, required. The account that finished the tour.
  - `completed_at`: string ISO-8601 UTC, required. When it was recorded.
- Published for every role. Consumers interested only in students correlate it
  with `STUDENT_REGISTERED`.

Example:

```json
{
  "event_id": "7c1d2e3f-4a5b-4c6d-8e9f-0a1b2c3d4e5f",
  "event_type": "TOUR_COMPLETED",
  "event_version": 1,
  "timestamp": "2026-09-27T14:10:00.456Z",
  "producer": "tema-01-users-service",
  "payload": {
    "user_id": "5d1e09d8-98e2-4ee7-b763-3cbf096a503a",
    "completed_at": "2026-09-27T14:10:00.440Z"
  }
}
```

### PROFILE_COMPLETED

- Description: published once per account, when onboarding closes: the guided
  tour is completed and, when the deployment requires it, GitHub is linked.
  With GitHub linking not required, the tour alone closes it. Unlinking GitHub
  does not reopen onboarding, so a later re-link publishes nothing.
- Event Type: `PROFILE_COMPLETED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: Notifications service (`tema-11`)
- Payload fields:
  - `user_id`: string UUID, required. The account whose onboarding closed.
  - `completed_at`: string ISO-8601 UTC, required. When it closed.
- `TOUR_COMPLETED` is always published before it for the same account.

Example:

```json
{
  "event_id": "9e8d7c6b-5a4f-4e3d-8c2b-1a0f9e8d7c6b",
  "event_type": "PROFILE_COMPLETED",
  "event_version": 1,
  "timestamp": "2026-09-27T14:12:30.789Z",
  "producer": "tema-01-users-service",
  "payload": {
    "user_id": "5d1e09d8-98e2-4ee7-b763-3cbf096a503a",
    "completed_at": "2026-09-27T14:12:30.770Z"
  }
}
```

### TERMS_VERSION_SCHEDULED

- Description: published when an admin schedules a Terms and Conditions
  version (`DRAFT` -> `SCHEDULED`), ahead of `TERMS_VERSION_PUBLISHED`. Lets
  `tpi-notifications` give users advance notice of a coming change instead of
  the first notice landing the same day the version already becomes `ACTIVE`.
  **Event published, no consumer confirmed yet** - same open coordination
  issue as the other two DEC-T15 events below.
- Event Type: `TERMS_VERSION_SCHEDULED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none yet (see above).
- Message Key: `termsVersionId`, same reasoning as `TERMS_VERSION_PUBLISHED`.
- Payload fields: same shape as `TERMS_VERSION_PUBLISHED` below, with the
  same `requires_approval` semantics - here `effective_from` is the date the
  version is *due* to become `ACTIVE`, not the date it already did.
  - `version_code`: string, required. The version that was just scheduled.
  - `effective_from`: string ISO-8601 UTC, required. When it is due to become `ACTIVE`.
  - `enforcement_date`: string ISO-8601 UTC, or `null`. From when it will start
    blocking non-acceptors; `null` means it never will.
  - `requires_approval`: boolean. `enforcement_date != null` spelled out, same as below.

Example:

```json
{
  "event_id": "7f6e5d4c-3b2a-4190-8d7c-6b5a4f3e2d1c",
  "event_type": "TERMS_VERSION_SCHEDULED",
  "event_version": 1,
  "timestamp": "2026-10-10T09:00:00.000Z",
  "producer": "tema-01-users-service",
  "payload": {
    "version_code": "v2",
    "effective_from": "2026-10-16T09:00:00.000Z",
    "enforcement_date": "2026-11-01T00:00:00.000Z",
    "requires_approval": true
  }
}
```

### TERMS_VERSION_SCHEDULE_CANCELLED

- Description: published when an admin cancels a SCHEDULED Terms and
  Conditions version (back to `DRAFT`), undoing a `TERMS_VERSION_SCHEDULED`
  that may have already gone out. Lets `tpi-notifications` retire or mark
  stale the advance notice it sent for this `version_code`, if its own
  model supports that - that part is up to them. **Event published, no
  consumer confirmed yet** - same open coordination issue as the other
  DEC-T15 events.
- Event Type: `TERMS_VERSION_SCHEDULE_CANCELLED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none yet (see above).
- Message Key: `termsVersionId`, same reasoning as `TERMS_VERSION_PUBLISHED`.
- Payload fields:
  - `version_code`: string, required. The version whose schedule was just cancelled.

Example:

```json
{
  "event_id": "9e8d7c6b-5a4f-4312-9d0c-1b2a3f4e5d6c",
  "event_type": "TERMS_VERSION_SCHEDULE_CANCELLED",
  "event_version": 1,
  "timestamp": "2026-10-12T15:30:00.000Z",
  "producer": "tema-01-users-service",
  "payload": {
    "version_code": "v2"
  }
}
```

### TERMS_VERSION_PUBLISHED

- Description: published when any Terms and Conditions version becomes
  `ACTIVE` - either the activation job promoting a due `SCHEDULED` version,
  or (for the very first version) the migration seed. **Event published, no
  consumer confirmed yet.** It exists so that `tpi-notifications`' already
  mature in-app channel can eventually show it; registering the trigger for
  it is a separate issue in that repo (DEC-T15 of
  `docs/SPEC-terms-of-service.md`), tracked but not implemented here.
- Event Type: `TERMS_VERSION_PUBLISHED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none yet (see above).
- Message Key: `termsVersionId`, not `userId` - this event concerns one
  document, not one account, and every platform user is a potential reader.
- Payload fields:
  - `version_code`: string, required. The version that became `ACTIVE`.
  - `effective_from`: string ISO-8601 UTC, required. When it became `ACTIVE`.
  - `enforcement_date`: string ISO-8601 UTC, or `null`. From when it starts
    blocking non-acceptors; `null` means it never does.
  - `requires_approval`: boolean, additive (DEC-T19) - present on every row
    published from here on, but absent on any outbox row written before this
    field existed and still pending delivery at deploy time. It spells out
    `enforcement_date != null` explicitly, so a consumer doesn't have to know
    that convention to tell a blocking version (needs explicit approval) from
    an auto-approved one (can be ignored/auto-dismissed). Still `event_version
    1`: a consumer that deserializes it as a nullable boolean and derives a
    missing value from `enforcement_date` itself needs no contract bump; one
    that assumes it is always present should treat its absence as "unknown",
    never as `false`.

Example:

```json
{
  "event_id": "3c2b1a0f-9e8d-47c6-b5a4-f3e2d1c0b9a8",
  "event_type": "TERMS_VERSION_PUBLISHED",
  "event_version": 1,
  "timestamp": "2026-10-16T09:00:00.000Z",
  "producer": "tema-01-users-service",
  "payload": {
    "version_code": "v2",
    "effective_from": "2026-10-16T09:00:00.000Z",
    "enforcement_date": "2026-11-01T00:00:00.000Z",
    "requires_approval": true
  }
}
```

### TERMS_VERSION_ENFORCEMENT_REACHED

- Description: published once, when the `ACTIVE` version's
  `enforcement_date` is crossed. **Event published, no consumer confirmed
  yet** - same reasoning and the same open coordination issue as
  `TERMS_VERSION_PUBLISHED`.
- Event Type: `TERMS_VERSION_ENFORCEMENT_REACHED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none yet (see above).
- Message Key: `termsVersionId`, same reasoning as `TERMS_VERSION_PUBLISHED`.
- Payload fields:
  - `version_code`: string, required. The version whose enforcement date was reached.
  - `enforcement_date`: string ISO-8601 UTC, required. The date that was reached.

Example:

```json
{
  "event_id": "1a0f9e8d-7c6b-45a4-93e2-d1c0b9a8f7e6",
  "event_type": "TERMS_VERSION_ENFORCEMENT_REACHED",
  "event_version": 1,
  "timestamp": "2026-11-01T00:01:00.000Z",
  "producer": "tema-01-users-service",
  "payload": {
    "version_code": "v2",
    "enforcement_date": "2026-11-01T00:00:00.000Z"
  }
}
```

## Domain: Identity audit

- Topic: `identity.audit.events`
- Message Key: the id of the affected record (`userId`, `entryId`,
  `requestId` or `attemptId`, depending on the event). It is outside the JSON value.
- Justification: records of who did what must stay ordered for the same
  record, while different records can be distributed across partitions.
- Every event still has its own unique `event_id`.
- Several payloads below carry a plain email address (PII): consumers must
  handle it under the same data-protection rules as any other place the
  platform stores or transmits an email.

### ROLE_CHANGED

- Description: published when an ADMIN or a GESTOR changes an account's role
  (`UserService.changeRole`).
- Event Type: `ROLE_CHANGED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none yet.
- Payload fields:
  - `user_id`: string UUID, required. The account whose role changed.
  - `old_role`: string, required. Role before the change.
  - `new_role`: string, required. Role after the change.
  - `changed_by`: string UUID, required. The operator who performed it.

### SESSIONS_REMOTELY_CLOSED

- Description: published when a person closes one or more of their other
  active sessions from the session-management screen. It is emitted only when
  at least one session was actually present and closed; repeating the request
  for an already closed session is idempotent and emits nothing.
- Event Type: `SESSIONS_REMOTELY_CLOSED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none yet. The event is retained as the security audit trail
  for remote session termination.
- Payload fields:
  - `user_id`: string UUID, required. The owner of the sessions.
  - `current_session_id`: string UUID, required. The session that performed the
    operation.
  - `closed_session_ids`: array of string UUIDs, required and non-empty. The
    sessions that were revoked by the operation.

Example:

```json
{
  "event_id": "3a5b7c9d-1e2f-4a6b-8c0d-2e4f6a8b0c1d",
  "event_type": "SESSIONS_REMOTELY_CLOSED",
  "event_version": 1,
  "timestamp": "2026-10-07T14:05:02.881Z",
  "producer": "tema-01-users-service",
  "payload": {
    "user_id": "5d1e09d8-98e2-4ee7-b763-3cbf096a503a",
    "current_session_id": "9eefdffb-436f-4f37-9613-2ab7afb89ced",
    "closed_session_ids": ["a194bad9-483d-4ce5-9613-2ab7afb89ced"]
  }
}
```

### GOOGLE_ACCOUNT_LINKED

- Description: published when the institutional code of a Google link request
  is correct and the link is saved. The Google address becomes the verified
  backup address in the same write. Never published for a wrong code or a
  request that is rejected: it is written in the same transaction as the link.
- Event Type: `GOOGLE_ACCOUNT_LINKED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none yet.
- Payload fields:
  - `user_id`: string UUID, required. The account the Google account was linked to.
  - `google_sub`: string, required. Google's stable id for the account.
  - `email`: string, required. The address Google reported (PII).
  - `replaced_secondary_email`: string or `null`. The backup address that was
    released by the link; `null` when there was none or it was the same address.
- The payload never carries the Google token.

Example:

```json
{
  "event_id": "c4a1f0b2-6d3e-4f7a-9b8c-1e2d3f4a5b6c",
  "event_type": "GOOGLE_ACCOUNT_LINKED",
  "event_version": 1,
  "timestamp": "2026-10-08T15:30:12.404Z",
  "producer": "tema-01-users-service",
  "payload": {
    "user_id": "5d1e09d8-98e2-4ee7-b763-3cbf096a503a",
    "google_sub": "110248495921238986420",
    "email": "ana.perez@gmail.com",
    "replaced_secondary_email": "respaldo.viejo@gmail.com"
  }
}
```

When there was no backup address to release, `replaced_secondary_email` is `null`.

### GOOGLE_ACCOUNT_UNLINKED

- Description: published when the Google link is removed, either by the person
  (`DELETE /me/google-link`) or because they replaced the backup address with an
  address other than Google's and accepted that Google is unlinked. The backup
  address is not part of this event.
- Event Type: `GOOGLE_ACCOUNT_UNLINKED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none yet.
- Payload fields:
  - `user_id`: string UUID, required. The account that lost the link.
  - `google_sub`: string, required. Google's stable id for the unlinked account.
  - `email`: string, required. The `google_email` that was stored (PII).

Example:

```json
{
  "event_id": "d5b2a1c3-7e4f-4a8b-8c9d-2f3e4a5b6c7d",
  "event_type": "GOOGLE_ACCOUNT_UNLINKED",
  "event_version": 1,
  "timestamp": "2026-10-08T15:42:51.078Z",
  "producer": "tema-01-users-service",
  "payload": {
    "user_id": "5d1e09d8-98e2-4ee7-b763-3cbf096a503a",
    "google_sub": "110248495921238986420",
    "email": "ana.perez@gmail.com"
  }
}
```

### GOOGLE_ACCOUNT_EMAIL_UPDATED

- Description: published when a sign-in with Google shows that the same Google
  account now reports another address and the stored address followed it. Not
  published when the new address cannot be used (the sign-in is refused and the
  link is kept) or when the address did not change.
- Event Type: `GOOGLE_ACCOUNT_EMAIL_UPDATED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none yet.
- Payload fields:
  - `user_id`: string UUID, required. The account the Google account is linked to.
  - `google_sub`: string, required. Google's stable id for the account.
  - `previous_email`: string, required. The address stored before (PII).
  - `email`: string, required. The address stored now (PII).

Example:

```json
{
  "event_id": "e6c3b2d4-8f5a-4b9c-9dae-3a4f5b6c7d8e",
  "event_type": "GOOGLE_ACCOUNT_EMAIL_UPDATED",
  "event_version": 1,
  "timestamp": "2026-10-09T09:12:33.915Z",
  "producer": "tema-01-users-service",
  "payload": {
    "user_id": "5d1e09d8-98e2-4ee7-b763-3cbf096a503a",
    "google_sub": "110248495921238986420",
    "previous_email": "ana.perez@gmail.com",
    "email": "ana.nueva@gmail.com"
  }
}
```

### TRUSTED_DEVICE_ADDED

- Description: published when a person asks to remember a browser after the
  second factor and the device is registered (`DEC-56`).
- Event Type: `TRUSTED_DEVICE_ADDED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none. Security audit trail only; nobody is notified.
- Payload fields:
  - `user_id`: string UUID, required.
  - `device_id`: string UUID, required. Id of the trusted device.
  - `device`, `browser`: strings, required. Coarse labels (e.g. `Windows`, `Chrome`);
    the raw user agent is never published.
  - `ip_address`, `country`, `city`: strings, nullable.
  - `created_at`: ISO-8601 instant, required.

### TRUSTED_DEVICE_REMOVED

- Description: published once per trusted device that stops being trusted.
- Event Type: `TRUSTED_DEVICE_REMOVED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none. Security audit trail only.
- Payload fields:
  - `user_id`: string UUID, required.
  - `device_id`: string UUID, required.
  - `reason`: string, required. `USER` (revoked by its owner, one or all),
    `EVICTED` (pushed out by a newer device at the limit), `LIMIT_REDUCED`
    (the administrator lowered the limit) or `SECURITY` (revoked after a theft signal).
- Note: password change/reset, deactivation, role change and terms revocation also remove
  every device of the account but do not publish this event per device.

### TRUSTED_DEVICE_THEFT_DETECTED

- Description: published when a rotated trusted-device token is presented again outside
  the grace window. Every device of the user is revoked.
- Event Type: `TRUSTED_DEVICE_THEFT_DETECTED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none. Security audit trail only.
- Payload fields:
  - `user_id`: string UUID, required.
  - `device_id`: string UUID, required. The device whose old token was replayed.
  - `revoked_devices`: integer, required. How many devices were revoked.

### ACCOUNT_CREATED_BY_ADMIN

- Description: published when an ADMIN manually creates another ADMIN account
  (`RF-ROL-03`, `UserService.create`).
- Event Type: `ACCOUNT_CREATED_BY_ADMIN`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none yet.
- Payload fields:
  - `user_id`: string UUID, required. The created account.
  - `email`: string, required. The account email.
  - `role`: string, required. Always `ADMIN` today.
  - `created_by`: string UUID, required. The operator who created it.

### WHITELIST_ENTRY_ADDED

- Description: published when an ADMIN or a GESTOR directly authorizes an
  email for registration (`WhitelistService.add`).
- Event Type: `WHITELIST_ENTRY_ADDED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none yet.
- Payload fields:
  - `entry_id`: string UUID, required. The created whitelist entry.
  - `email`: string, required. The whitelisted email.
  - `role`: string, required. `PROFESSOR` or `GESTOR`.
  - `added_by`: string UUID, required. The operator who added it.

### WHITELIST_ENTRY_REMOVED

- Description: published when an ADMIN or a GESTOR removes an email
  authorization (`WhitelistService.remove`). Does not affect existing accounts.
- Event Type: `WHITELIST_ENTRY_REMOVED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none yet.
- Payload fields:
  - `entry_id`: string UUID, required. The removed whitelist entry.
  - `removed_by`: string UUID, required. The operator who removed it.

### WHITELIST_REQUEST_RESOLVED

- Description: published when an ADMIN or a GESTOR approves or rejects a
  professor's whitelist request (`WhitelistService.resolve`).
- Event Type: `WHITELIST_REQUEST_RESOLVED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none yet.
- Payload fields:
  - `request_id`: string UUID, required. The resolved request.
  - `requested_email`: string, required. The email that was requested.
  - `approved`: boolean, required. Whether the request was approved.
  - `resolved_by`: string UUID, required. The operator who resolved it.

### ADMIN_BOOTSTRAP_CREATED

- Description: published when the initial ADMIN of a clean installation is
  created (`RF-USR-01`, `AdminBootstrap`).
- Event Type: `ADMIN_BOOTSTRAP_CREATED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none yet.
- Payload fields:
  - `user_id`: string UUID, required. The created administrator account.
  - `email`: string, required. The administrator email.

### ADMIN_BREAKGLASS_RECOVERY

- Description: published when an administrator account is recovered through
  the break-glass command (`RF-ROL-04`, `AdminRecoveryCommand`).
- Event Type: `ADMIN_BREAKGLASS_RECOVERY`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none yet.
- Payload fields:
  - `user_id`: string UUID, required. The recovered administrator account.
  - `email`: string, required. The administrator email.

### INVITATION_TOKEN_ISSUED

- Description: a magic link was issued or rotated for a roster entry.
- Event Type: `INVITATION_TOKEN_ISSUED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Message Key: `rosterEntryId`.
- Payload fields: `roster_entry_id`, `course_cohort_id`, `kind`, `expires_at`.
- Never carries the token nor the link.

### INVITATION_SESSION_ISSUED

- Description: a magic link emitted a real session. It is the audit trail of
  the accepted risk (password and second factor replaced by the mailbox).
- Event Type: `INVITATION_SESSION_ISSUED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Message Key: `userId`.
- Payload fields: `user_id`, `roster_entry_id`, `course_cohort_id`, `occurred_at`.

### INVITATION_TOKEN_LOCKED

- Description: the wrong-code budget of an invitation was exhausted and the
  link was burned.
- Event Type: `INVITATION_TOKEN_LOCKED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Message Key: `rosterEntryId`.
- Payload fields: `roster_entry_id`, `course_cohort_id`, `attempts`, `occurred_at`.

### INVITATION_TOKEN_REVOKED

- Description: an ADMIN revoked the live links of a cohort or of one
  (cohort, e-mail) pair.
- Event Type: `INVITATION_TOKEN_REVOKED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Message Key: `courseCohortId`.
- Payload fields: `course_cohort_id`, `email` (`null` when the whole cohort was
  revoked), `revoked_by`, `occurred_at`.

### TOTP_ENABLED

- Description: published when a user proves the pending TOTP secret with its first code and the
  second factor becomes active (`TotpService.confirm`). It is written in the same transaction as
  the activation, so a rejected confirm publishes nothing. Issuing the secret (`setup`) publishes
  nothing: a secret that no code has proven is not a second factor yet.
- Event Type: `TOTP_ENABLED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none. Security audit trail only; nobody is notified.
- Message Key: `user_id`.
- Payload fields:
  - `user_id`: string UUID, required.
  - `occurred_at`: string ISO-8601 instant, required.
- The payload never carries the secret, a code or a recovery code.

### TOTP_DISABLED

- Description: published when a user turns the TOTP second factor off (`TotpService.disable`),
  after the password and a code were accepted. Same transaction as the change.
- Event Type: `TOTP_DISABLED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none. Security audit trail only; nobody is notified.
- Message Key: `user_id`.
- Payload fields: the same as `TOTP_ENABLED`.

### TOTP_RECOVERY_CODES_REGENERATED

- Description: published when a user replaces the recovery codes with new ones
  (`TotpService.regenerateRecoveryCodes`). The confirm that first issues codes publishes
  `TOTP_ENABLED` instead.
- Event Type: `TOTP_RECOVERY_CODES_REGENERATED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none. Security audit trail only; nobody is notified.
- Message Key: `user_id`.
- Payload fields: the same as `TOTP_ENABLED`. Neither the old nor the new codes are published.

### PASSWORD_CHANGED (audit copy)

- Description: the `PASSWORD_CHANGED` event of the Users domain, written a second time to this
  topic in the same transaction, so the audit trail has it without consumers of
  `users.events` being involved.
- Event Type: `PASSWORD_CHANGED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none. Security audit trail only.
- Message Key: `user_id`.
- Payload fields: the same as `PASSWORD_CHANGED` in the Users domain (`user_id`, `changed_at`,
  `trigger`). It carries no password, hash or link.

### LOGIN_LOCKED

- Description: published when failed logins lock an **existing** account. Failed attempts are not
  published one by one: that would record every address anyone types, registered or not. Only the
  first refusal of each lock is published; the refusals during the same lock are not, and an
  address that has no account publishes nothing. A new lock after the previous one expired is
  published again.
- Event Type: `LOGIN_LOCKED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none. Security audit trail only; the account owner is not notified.
- Message Key: `user_id`.
- Payload fields:
  - `user_id`: string UUID, required.
  - `occurred_at`: string ISO-8601 instant, required.
  - `lock_seconds`: integer, required. How long the lock lasts from that refusal.
- The payload carries neither the address nor the password. It is written in a transaction of its
  own, because the refused login rolls its own back; if it cannot be written the login still
  answers `too-many-attempts`.
- Only locks of the password login are published. The Google sign-in has its own lock, counted per
  Google id before any account is looked up, and it is not published.

### ASSESSMENT_TOKEN_REVOKED

- Description: published when a service client revokes the assessment tokens of an attempt
  (`DELETE /api/users/auth/assessment-tokens/{attempt_id}`). Issuing tokens is routine and high
  volume and is not published. The event is written before the revocation is applied and rolls
  back with it, so nothing is reported that did not happen. A refused request publishes nothing.
- Event Type: `ASSESSMENT_TOKEN_REVOKED`
- Event Version: `1`
- Producer: `tema-01-users-service`
- Known consumer: none. Security audit trail only.
- Message Key: `attempt_id`.
- Payload fields:
  - `client_id`: string, required. The service client that asked for the revocation.
  - `attempt_id`: string UUID, required.
  - `occurred_at`: string ISO-8601 instant, required.
- The revocation is idempotent, so a repeated request publishes another event: the request is
  idempotent, the evidence is not. No token is ever published.

## Domain: Notifications


- Topic: `notifications.events`
- Message Key: aggregate identifier (`userId` for account notifications;
  `whitelistEntryId` for pre-registration whitelist invitations).
- Justification: notification requests for the same aggregate must preserve their
  relative order, while notifications for different aggregates can be processed in parallel.
- The Message Key is outside the JSON value and is not the `event_id`.
- Producer: `tema-01-users-service`
- Known consumer: Notifications service
- **Wire: snake_case.** tpi-notifications deserializes every message of this
  topic with a Jackson `SNAKE_CASE` mapper (`spring.jackson.property-naming-strategy`
  in its `application.yml`) and dead-letters an envelope whose `event_id` does not
  bind. Mail requests are serialized with a dedicated snake_case mapper
  (`NotificationEventPublisher`); a service-wide naming strategy is still
  forbidden because it would also rename the Cursos (E2/E3) and audit contracts,
  whose consumers read camelCase.

### Shared mail-request schema

Every event in this domain uses version `1` and the standard platform envelope,
serialized snake_case:

| Field | Type | Required | Notes |
|---|---|---|---|
| `event_id` | string UUID | yes | Unique delivery and idempotency identifier. It is not the Kafka key. |
| `event_type` | string | yes | Selects the Notifications template; values are inventoried below. |
| `event_version` | integer | yes | `1` for every event currently published. |
| `timestamp` | string ISO-8601 UTC | yes | Time at which the outbox event was created. |
| `producer` | string | yes | Always `tema-01-users-service`. |
| `payload.to` | string email | yes | Destination email address. |
| `payload.variables` | object | yes | Exact template-variable schema for the selected event type. |
| `payload.correlation_id` | string UUID | no | Quoted back by the delivery result. E4 uses the `roster_entry_id`; omitted when null. |
| `payload.organization` | object | no | Organization branding resolved from the persisted recipient or invitation; omitted for platform accounts. |
| `payload.organization.display_name` | string | yes, when `organization` is present | Validated public display name, falling back to the organization name. |
| `payload.organization.logo_url` | HTTPS URL | no | Validated public logo URL; omitted when no valid logo is configured. |
| `payload.organization.primary_color` | string | no | Validated `#RGB` or `#RRGGBB` brand color. |

The topic is `notifications.events` for every row. Unless a row says otherwise,
the Kafka key and outbox aggregate id are the recipient's `user_id`, and the
aggregate type is `user`.

Users leaves `payload.to` and `payload.variables` unchanged when adding branding.
The Notifications consumer's mail payload ignores unknown properties, so older
consumers can continue reading requests with `payload.organization`. Users does
not send `email_domain`: its organization email-domain list controls account
registration and does not configure a sender domain.

### Mail event inventory

| Event Type | Trigger | Version | Kafka key / aggregate | `payload.variables` schema |
|---|---|---:|---|---|
| `EMAIL_2FA` | A login challenge is generated. | 1 | `userId` / `user` | `firstNames`: string; `code`: string |
| `EMAIL_ACCOUNT_ACTIVATION` | A new account receives its single-use activation link. | 1 | `userId` / `user` | `firstNames`: string; `enlace`: string URL to `/activate?token=...` |
| `EMAIL_RESET_PASSWORD` | A password-reset token is issued for an existing account. | 1 | `userId` / `user` | `firstNames`: string; `enlace`: string URL to `/reset?token=...` |
| `EMAIL_SECONDARY_EMAIL_CHANGE_CODE` | Someone asks to store a backup address. The code goes to the institutional mailbox before the address is saved. | 1 | `userId` / `user` | `firstNames`: string; `code`: string; `correo`: string, the new address (not the recipient) |
| `EMAIL_SECONDARY_EMAIL_VERIFICATION` | A backup address was stored and the new mailbox must prove it can receive mail. | 1 | `userId` / `user` | `firstNames`: string; `enlace`: string URL to `/secondary-email?token=...` |
| `EMAIL_GOOGLE_LINK_CODE` | Someone asks to link a Google account. The code goes to the institutional mailbox before anything is saved. | 1 | `userId` / `user` | `firstNames`: string; `code`: string; `correo`: string, the address Google reported (not the recipient) |
| `EMAIL_WHITELIST_REQUEST_PENDING` | A student is activated without a confirmed course-roster match. | 1 | `userId` / `user` | `firstNames`: string; `accountStatus`: string, currently `PENDING_COURSE` |
| `EMAIL_WHITELIST_REQUEST_RESOLVED` | A pending student is confirmed by Courses and becomes active. | 1 | `userId` / `user` | `firstNames`: string |
| `EMAIL_BREAKGLASS_ALERT` | Break-glass recovery creates an administrator; every other active administrator is alerted. | 1 | recipient `userId` / `user` | `adminId`: string UUID of the recovered administrator |
| `EMAIL_WHITELIST_SUBMISSION` | A professor requests that an email be added to the whitelist; every active ADMIN and GESTOR is notified. | 1 | recipient `userId` / `user` | `emailSolicitado`: string email; `reason`: string |
| `EMAIL_WHITELIST_DECISION` | An ADMIN or GESTOR approves or rejects a professor's whitelist request. | 1 | requester `userId` / `user` | `firstNames`: string; `emailSolicitado`: string email; `resultado`: `APPROVED` or `REJECTED`; `reason`: string, empty when absent |
| `EMAIL_WHITELIST_REGISTRATION_INVITATION` | An email is authorized directly as PROFESSOR/GESTOR or a professor request is approved, unless a non-deleted account already exists. | 1 | `whitelistEntryId` / `whitelist` | `role`: `PROFESSOR` or `GESTOR`; `enlace`: string URL to `/register` |
| `EMAIL_COURSE_INVITATION_EXISTING` | A batch invited an e-mail that already has an ACTIVE account. | 1 | `rosterEntryId` / `roster-entry` | `materia`: string; `enlace`: URL to `/invitation#token=...`; `vence_en_horas`: string hours |
| `EMAIL_COURSE_INVITATION_NEW` | A batch invited an e-mail with no account or a `RESUME` one. | 1 | `rosterEntryId` / `roster-entry` | `materia`: string; `enlace`: URL to `/invitation#token=...`; `vence_en_horas`: string hours |
| `EMAIL_LOGIN_NOTICE` | A magic link emitted a session. | 1 | `userId` / `user` | `firstNames`: string; `fecha`: string ISO-8601 |
| `EMAIL_NEW_DEVICE_LOGIN` | A known account logs in from a device or place it has not used inside the retention window. | 1 | `userId` / `user` | `firstNames`: string; `fecha`: string ISO-8601; `dispositivo`: string, e.g. `Chrome en Windows` or `Dispositivo desconocido`; `ubicacion`: string, e.g. `AR, Cordoba`, empty when the place is unknown |

All listed variable fields are required in the producer payload. Adding,
removing, or renaming one is a contract change and must be coordinated with the
Notifications template catalog.

Known device/place only spans the login-history retention window (30 days by
default, DEC-53): a device or place not used for 30 days counts as new again,
and an account with no login in that window returns to the silent baseline.

Example:

```json
{
  "event_id": "6d70d204-d33d-47ea-9751-f12ab7f718a2",
  "event_type": "EMAIL_ACCOUNT_ACTIVATION",
  "event_version": 1,
  "timestamp": "2026-09-11T17:32:10.456Z",
  "producer": "tema-01-users-service",
  "payload": {
    "to": "student@frc.utn.edu.ar",
    "variables": {
      "firstNames": "Ana",
      "enlace": "https://app.example/activate?token=..."
    }
  }
}
```

## Consumed Contract: MAIL_DELIVERY_RESULT

- Domain: Notifications (E5)
- Topic: `notifications.events`
- Event Type: `MAIL_DELIVERY_RESULT`
- Event Version: `1`
- Producer: `tema-11-social-notifications`
- Consumer group: `users-service-invitation-delivery`
- Contract keys: `users.kafka.mail-delivery.{event-type,event-version,producer}`.
- Wire: snake_case, like the rest of the topic.

This service consumes E5 to close the loop on the invitation mails it queued as
E4. It is not the source of the panel: Cursos consumes the same event for that.

| Field | Type | Required | Notes |
|---|---|---|---|
| `payload.mail_event_id` | string UUID | yes | `event_id` of the E4 this result answers. |
| `payload.correlation_id` | string UUID | no | Echo of the E4 value (`roster_entry_id` for invitations). Informational. |
| `payload.recipient` | string email | yes | Address the mail was sent to. Checked against the token. |
| `payload.occurred_at` | string ISO-8601 UTC | yes | Moment the provider reported the outcome. |
| `payload.status` | string | yes | `SENT`, `FAILED` or `BOUNCED`. There is no `EXPIRED`. |
| `payload.reason` | string | no | Provider reason, stored truncated to 200 characters. |

Behavior:

- **Join.** `payload.mail_event_id` resolves to `invit:mail:{mailEventId}`, an
  index from the E4 id to the SHA-256 of the token that mail carried. It is
  written in the same transaction that queues the mail and is deleted with the
  link (redeem, revoke, rotation, rollback). An id this service never queued, or
  one whose link was rotated, redeemed, revoked or expired, is discarded.
- **State.** The result is stored on the invitation token (`v: 1`,
  `deliveryStatus`, `deliveryUpdatedAt`, `deliveryReason`, `mailEventId`). The
  new fields are additive, so an older pod keeps reading the value during a
  rolling deploy. Delivery states only move forward: `QUEUED → SENT|FAILED|BOUNCED`,
  `SENT → FAILED|BOUNCED`, `FAILED → BOUNCED`. The provider's clock never decides
  control flow: an out-of-order result is still applied and only the stored
  stamp is monotonic (`max(stored, occurred_at)`).
- **Write.** Compare-and-set on the value just read (Lua `GET` + `SET KEEPTTL`),
  never a save: a link redeemed, revoked or rotated in between fails the write
  instead of being recreated. Five attempts, then
  `InvitationDeliveryContendedException` (retryable, not poison) and a Kafka
  retry with the claim rolled back.
- **Idempotency.** The event id is claimed in `processed_events` with type
  `MAIL_DELIVERY_RESULT` (the configured contract type); a redelivery is a no-op.
  The index is checked first, so a result for a mail another service queued is
  ignored without a claim.
- **Poison.** Wrong `producer` or a malformed payload of this type is parked in
  `notifications.events.DLT` without retries (3 retries × 2 s are reserved for
  transient failures). Other types on this shared topic, unsupported versions
  and unreadable JSON are ignored and never dead-lettered.

## Consumed Contract: GLOBAL_CONFIGURATION_CHANGED

- Domain: Backoffice
- Topic: `administration.events` (`users.kafka.topics.administration-events`)
- Event Type: `GLOBAL_CONFIGURATION_CHANGED`
- Event Version: `1`
- Producer: `tema-12-backoffice-service`
- Use in Users: an **invalidation hint only**. The broker does not authenticate producers,
  so nothing beyond `event_type` and `payload.param_key` is trusted. A key Users tracks (the
  institutional domains, and the trusted-device limit `users.trusted-device.backoffice-key`,
  `DEC-56`) asks for an authenticated, throttled `GET /api/backoffice/parameters/{key}`; only
  that answer changes the value.
- Trusted-device limit: an integer in `[0, 10]` (`0` turns the feature off). Anything else is
  discarded and the last good value is kept; without a first read the default is `5`.

## Consumed Contract: STUDENT_ENROLLED

- Domain: Courses
- Topic: `courses.events`
- Event Type: `STUDENT_ENROLLED`
- Event Version: `1`
- Producer: `tema-02-cursos-matricula`
- Message Key: `enrollmentId`, defined by Courses. This service does not infer
  or redefine it.
- Payload fields read by this service:
  - `student_id`: string UUID, required. The account to activate.
  - `validation_type`: string, required. `ROSTER_MATCH`, `INVITATION_CODE` or
    `MANUAL_TEACHER`. Courses publishes the event only for a VALIDATED
    enrollment, so all three enable the account.
  - `course_cohort_id`: string UUID, required. Owned by Courses; read to
    validate the payload and then discarded (DEC-09).
- Other payload fields (`enrollment_id`, `enrolled_at`) are ignored.

Unknown event types and unknown versions are ignored safely. Invalid envelopes
or invalid payloads are rejected before any business state is changed.

Courses republishes this event on redelivery to recover lost messages, and
every copy carries a new `event_id`. `processed_events` dedupes only a repeated
`event_id`; what keeps a copy from resending the enabling mail is the account
state: the mail goes out only when the account actually moves to `ACTIVE`.

### Retry and dead-letter policy (`courses.events`)

The consumer's error handler (`KafkaConfig.kafkaErrorHandler`) applies:

- A record that fails is retried **3 times** with a fixed **2 s** wait (4
  attempts in total), then published to the dead-letter topic and the offset
  advances.
- The dead-letter topic is derived as `<topic>.DLT`, so `courses.events.DLT`,
  on the same partition number as the source record. Standard
  `kafka_dlt-*` headers carry the original topic, partition, consumer group
  and the exception.
- **Poison records are not retried**: invalid JSON, a producer that does not
  match the contract, an invalid payload or a `student_id` that is not a UUID
  throw `CourseEventPoisonException` and go straight to the DLT.
- Transient or state failures (unknown user, database error, an invalid account
  transition such as `STUDENT_ENROLLED` for a user still in `PENDING_EMAIL`)
  are retried, then dead-lettered.
- **Discarded, not dead-lettered**: unknown event types, unsupported versions,
  envelopes that cannot be built, duplicate `event_id`s, results that do not
  enable the account, and events for an account that is already `ACTIVE`.

### Behavior while a student is `PENDING_COURSE`

After the email is verified, a student stays in `PENDING_COURSE` when the
roster check answers `NOT_MEMBER` (Courses answered 404) or `UNAVAILABLE`
(timeout, 5xx, 401/403). The visible response and the mail are the same in both
cases (anti-enumeration); the cause is only logged. `STUDENT_REGISTERED` is
published in every case.

What releases the student (`PENDING_COURSE` to `ACTIVE`, one
`WHITELISTING_RESOLVED` mail):

1. `STUDENT_ENROLLED` from Courses (any of `ROSTER_MATCH`, `INVITATION_CODE`,
   `MANUAL_TEACHER`), for example after a professor approves a pending
   enrollment.
2. The periodic reconciler (`PendingCourseReconciler`): it re-calls
   `roster-membership` for `STUDENT` accounts in `PENDING_COURSE` and activates
   them on `MEMBER`. It needs the invitation code kept in Redis. Cadence, maximum
   attempts per student and batch size are configurable
   (`users.courses.reconcile-delay`, default 5 min;
   `users.courses.reconcile-max-attempts`, default 12;
   `users.courses.reconcile-batch-size`, default 50; `users.courses.reconcile-enabled`).
   Each attempt is reserved with an atomic counter before calling Courses, so
   several instances never call Courses more than the maximum; an `UNAVAILABLE`
   answer gives the attempt back and marks nothing. When the invitation code is
   gone, or the instance holding the last attempt gets a definite "not on the
   roster", the reconciler stops re-checking that account
   (`users.reconcile_given_up_at`) and no longer reads it on later ticks. A
   reservation past the maximum never marks the account: it is given back, since
   the last call may still be in flight and be refunded. The marks per tick are
   bounded by the batch size. The account stays `PENDING_COURSE` and
   `STUDENT_ENROLLED` is the only thing that activates it from then on.
3. The invitation code lives in Redis for a configurable TTL
   (`users.registration.invitation-ttl`, default 7 days, `P7D`), renewed when
   the activation link is resent.

Whichever path arrives second is a no-op: the transition decides, so no second
mail is sent.

## Consumed Contract: COHORT_INVITATIONS_REQUESTED

- Domain: Courses
- Topic: `courses.events`
- Event Type: `COHORT_INVITATIONS_REQUESTED`
- Event Version: `1`
- Producer: `tema-02-cursos-matricula`
- Message Key: `courseCohortId`, defined by Courses.
- Payload fields read by this service:
  - `batch_id`: string UUID, required. Cursos derives the `event_id` from it
    (`UUID.nameUUIDFromBytes`), so a retry of the same batch is the same event.
  - `course_cohort_id`, `course_name`: required.
  - `link_ttl_seconds`: TTL Cursos asks for; Usuarios clamps it to
    `[1 h, users.invitations.max-link-ttl]` and reports the real expiry in E2.
  - `resend`: `false` keeps a live link and re-publishes E2 without a new mail;
    `true` rotates the token. The wrong-code counter is per (cohort, e-mail)
    and survives the resend (contract rule 2); only a successful redeem or the
    counter's own TTL clears it.
  - `entries[]`: `roster_entry_id`, `email`. Up to 200 entries per message;
    a bigger roster arrives in several batches. Usuarios additionally enforces
    `users.invitations.max-entries-per-event` (default 500) as its own safety
    ceiling: a payload above it is poison and goes straight to the DLT, while
    the producer contract stays at 200.

Idempotency: the event id is claimed in `processed_events`, so a redelivery is
a no-op. Unknown types and versions are ignored; an invalid producer or payload
is poison and goes straight to `courses.events.DLT` (no retries).

Unreadable JSON cannot be attributed to any contract: the invitation listener
ignores it and the poison decision for `courses.events` stays with the
course-validation listener, so no record lands twice in the DLT. A record whose
type, version and producer match E1 but whose payload is invalid (a missing
`batch_id`, for example) is poison: the invitation listener dead-letters it with
no retries, even though the course-validation group discards it as unknown.

Retention: the E4 mail request carries the link (`enlace`) as a secret in
transit, so the dispatched outbox rows and the notifications retry/DLT topics
must be purged on a bounded schedule (contract rule 5). Usuarios never logs the
link, the token or the e-mail.

## Domain: Privacy (`privacy.events`)

Topic `privacy.events` (and `privacy.events.DLT`) carries the data-subject-rights events. It is **not compacted** and is still pending approval of the Social and Notifications team that governs the broker. Until it is approved and `users.privacy.events.publish-enabled=true`, events stay `PENDING_PUBLICATION` in `privacy_pending_events` and nothing is lost. Reading the answers of the other services is off until `users.privacy.events.consume-enabled=true`.

- Envelope: `event_id`, `event_type`, `event_version` (1), `timestamp`, `producer`, `payload`, `organization_id` (also a header; null for platform accounts).
- Key: `user_id`; `institution_id` for audit and templates; `service` for jobs. Events never carry name, e-mail, student number or the new values of a rectification.
- Producer names are short service names; `tpi-course`, `course-service` and `course` are the same producer.
- Poison records (unknown producer, unknown execution or hold, status out of contract) are not retried: they go straight to `privacy.events.DLT`.
- Duplicate answers are harmless: erasure and export answers are keyed by `(execution_id, service, phase)`, hold acknowledgements by `(hold_id, service, hold_event)`, hold requests by `event_id`.
- The full list of events, who publishes and who answers is in [privacy/EVENTS.md](privacy/EVENTS.md); the expansion order for the other services is in [privacy/EXPANSION-GUIDE.md](privacy/EXPANSION-GUIDE.md).
- Wire classes and fixtures: `privacy-starter` 0.1.0 (`WireContractTest` pins `fixtures/*.json`) covers the request notices and the admin tasks (`DATA_RIGHTS_REQUEST_*`, `PRIVACY_TASK_*`); the orchestration events of this table are built as maps with the keys listed in EVENTS.md until the starter grows them.

## Transactional Outbox


Business changes and their events are persisted in the same SQL transaction in
`outbox_events`. Each row stores:

- `outbox_id`: internal UUID primary key.
- `event_id`: unique UUID copied into the envelope.
- `event_type`: stable event type.
- `aggregate_type`: affected business entity type.
- `aggregate_id`: affected entity UUID.
- `destination_topic`: domain topic.
- `message_key`: Kafka Message Key stored outside the JSON envelope.
- `payload`: complete serialized envelope.
- `status`: `PENDING`, `IN_PROGRESS`, `PUBLISHED`, `PARKED`, or the legacy `FAILED`.
- `attempts`: failed publication attempts.
- `first_failed_at`: first recorded failure, used by the parking retry window.
- `next_attempt_at`: earliest time a failed row may be claimed again; `NULL` means due now.
- `lease_token` / `lease_until`: claim ownership and expiry while `IN_PROGRESS`.
- `created_at`: event creation time.
- `published_at`: broker-confirmed publication time, when available.

The poller claims only due `PENDING` (and legacy `FAILED`) rows or expired
`IN_PROGRESS` rows. It marks a row `PUBLISHED` after the broker acknowledges it.
A retryable failure returns the row to `PENDING`, deferred through
`next_attempt_at` with capped exponential backoff, and parks it after
`users.outbox.retry-window` (default `PT24H`) since `first_failed_at`. A failure
that cannot succeed on retry (serialization, record too large, unknown topic,
authorization) is parked immediately. Parking is terminal until an operator
redrives the row (`docs/runbooks/outbox-parked-events.md`).

Order is kept per `message_key`: only the oldest unpublished row of each key can
be claimed, so a row waiting for a retry holds back the newer rows of its own key.
"Oldest" means the lowest `(created_at, outbox_id)` pair: rows sharing a `created_at`
are ordered by `outbox_id`, so a tie is always broken the same way.
Rows of other keys are not held back. A row that is `PUBLISHED` or `PARKED` stops
holding its key back; a legacy `FAILED` row does not, because it is recoverable.
