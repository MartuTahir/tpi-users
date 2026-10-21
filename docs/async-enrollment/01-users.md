# Async student enrollment — users-service work

Status: **implemented on feature/async-roster-enrollment (PR to develop)**. Base branch: `develop` (HEAD `0959f22`).
Suggested branch: `feature/async-roster-enrollment` (see the `gitflow` skill; PR targets `develop`).

## Goal

When a student's institutional email is **not** in the cohort roster (Courses answers `404`) or Courses is
unavailable, the account must wait in `PENDING_COURSE` until Courses publishes `STUDENT_ENROLLED` on
`courses.events` — the same topic and listener the happy path already uses. The professor-facing side
(pending list, notification, approval) lives in Courses and Notifications; see
`02-courses.md` and `03-courses-to-notifications.md` (shared separately).

## Kafka wire

Wire: snake_case for the envelope and event payload fields. Map keys inside
payload values, such as mail template variables, keep their contracted names.

## End-to-end flow

1. Student signs up (`POST /registration/student`) with `invitationCode` and `legajo`. The code is kept in Redis
   (`invitacion:{email}`, `users.registration.invitation-ttl`, default 7 days). No call to Courses yet.
   Sign-up also clears the reconciler's attempt counter (`invitacion-intentos:{email}`), so a re-registration starts
   with a fresh budget.
2. Student activates the email (`/activate`). For `Role.STUDENT`, `RegistrationService.activate` calls
   `CourseRosterClient.check(invitationCode, email)`:
   - `MEMBER` → `activateAfterCourseValidation()` → `ACTIVE`.
   - `NOT_MEMBER` (404) or `UNAVAILABLE` (timeout, 5xx, 401/403) → stays `PENDING_COURSE`.
3. In every case users publishes `STUDENT_REGISTERED` through the outbox (`user_id`, `student_number`,
   `invitation_code`, `institutional_email`).
4. Courses consumes it and creates the enrollment: `VALIDATED` (publishes `STUDENT_ENROLLED`) or `PENDING`
   (a professor decides).
5. When a professor approves, Courses publishes `STUDENT_ENROLLED` with `validation_type = MANUAL_TEACHER`.
   `CourseValidationListener` activates the account.

The roster is queried **at email activation** (decision confirmed with Ramiro), not at sign-up. Do not move it.

## What already exists (do not rebuild)

| Piece | Where |
|---|---|
| Sync roster check + 404/unavailable handling | `users/services/RegistrationService.java` (`activate`), `users/courses/CourseRosterClient.java` |
| `STUDENT_REGISTERED` via outbox | `RegistrationService.StudentRegisteredPayload`, `shared/events/AccountEventPublisher.java` |
| `STUDENT_ENROLLED` consumer, idempotent (`processed_events`) | `users/listeners/CourseValidationListener.java` (accepts `ROSTER_MATCH`, `INVITATION_CODE`, `MANUAL_TEACHER`) |
| Retry + DLT `courses.events.DLT` | `config/KafkaConfig.java` (`kafkaErrorHandler`), PR #69 |
| State machine | `users/entities/User.java` (`activateAfterCourseValidation`), `users/enums/AccountStatus.java` |

## Tasks

### U1 · Tell NOT_MEMBER and UNAVAILABLE apart (DECIDED: same mail, cause in the log)
Today both send the same `REQUEST_PENDING` mail and the cause is lost. **Decided:** same mail and same visible response
(AGENTS.md rule 5, anti-enumeration — a different text would reveal whether an email is in the roster), but record the
cause as a log line so support can tell "not in the roster" from "Courses was down". There is no audit entry: the audit
mechanism is entity history, which does not fit a transient cause. `RosterMembership`
already has the three values. Follow the existing logging rules (rule 7).

### U2 · Renew the invitation-code TTL on resend
`sendActivationLink` does not renew `invitacion:{email}`. If the activation link expires and is resent, the code can
expire before activation and `readInvitationCode` fails. Renew it together with the new token.

### U3 · Reconcile users stuck in `PENDING_COURSE` (DECIDED)
Nothing re-checks the roster later. Add a scheduled job (same style as `OutboxPoller`) that re-calls
`roster.check(invitationCode, email)` for `STUDENT` users in `PENDING_COURSE` and activates them on `MEMBER`.
Decisions (confirmed with Ramiro):
- **No migration.** The invitation code stays in Redis (`invitacion:{email}`), but its TTL is extended from 24h to a
  configurable window (default 7 days) so the reconciler can still read it. The activation token keeps its own TTL.
- **Cadence and attempts are properties** under `users.courses.*` (defaults: every 5 min, max 12 attempts), same style
  as `users.outbox.polling-delay`. The attempt counter is kept in Redis next to the code; when it runs out the job stops
  and the user keeps waiting for `STUDENT_ENROLLED`. Only `NOT_MEMBER` spends an attempt; `UNAVAILABLE` (Courses
  down or timing out) does not, so an outage cannot exhaust the budget of every pending student.
- Users without a code in Redis (expired or never saved) are skipped, not failed.
- **Update (Taiga 9814):** two parts of this design changed.
  - The attempt counter is now atomic: an attempt is reserved with a single Redis `INCR` before calling Courses, and
    an `UNAVAILABLE` answer gives it back, so concurrent instances cannot undercount and the outage rule above still
    holds. Its TTL is fixed from the first attempt instead of renewed on each one. A reservation past the maximum is
    given back and never decides anything: the last call may still be in flight and be refunded.
  - The "no migration" decision no longer holds. Once a user has no code left, or the instance holding the last
    attempt gets a definite "not on the roster", the job sets `users.reconcile_given_up_at` (migration V124) and stops
    re-reading that user; before, the job re-read such users on every tick for as long as they stayed `PENDING_COURSE`.
    The marks that need no Courses call are bounded per tick by the batch size. The user stays `PENDING_COURSE` and
    activates only on `STUDENT_ENROLLED`: no flow gives a `PENDING_COURSE` student a new invitation code, so nothing
    clears the mark.
- It re-checks every `PENDING_COURSE` student, not only the `UNAVAILABLE` ones: this also covers a professor uploading
  the roster later. Never throw out of the job; one failing user must not stop the others.
- Cost for Courses: each pending user adds up to one `roster-membership` call per tick, so keep the batch size bounded
  (property) and send the usual service token and request id. Courses is informed in `02-courses.md`.

### U4 · `STUDENT_ENROLLED` arriving while the user is `PENDING_EMAIL` (DECIDED: keep)
Keep today's behavior: `InvalidTransitionException` → 3 retries → `courses.events.DLT`. Practically impossible, because
`STUDENT_REGISTERED` is only published after the email is verified. Only add a test that pins it.

### U5 · Tests
- `RosterActivationIT`: NOT_MEMBER and UNAVAILABLE both leave `PENDING_COURSE`; cause recorded (U1).
- `CourseValidationListenerIT`: full `MANUAL_TEACHER` path (`PENDING_COURSE` → `ACTIVE`), including redelivery with a new `event_id`.
- New tests for the reconciler (U3: activates on MEMBER, skips users without a code, stops after max attempts, one failure does not stop the batch) and the TTL renewal (U2).
- Run `mvn test` and `mvn verify` (Testcontainers needs Docker).

### U6 · Docs
- `docs/KAFKA-EVENT-CONTRACTS.md`: document the DLT and retry policy, `PENDING_COURSE` behavior, and
  `institutional_email` in `STUDENT_REGISTERED` (today only mentioned in prose).
- Add a sequence diagram of this flow to `docs/app_doc/diagrams/sequences_diagram.md`.

## Decisions taken with Ramiro (2026-10-02)

1. U1: same mail for NOT_MEMBER and UNAVAILABLE; cause only in the log (no audit entry).
2. U3: no migration; extend the Redis TTL of the invitation code (configurable, default 7 days); reconciler cadence,
   max attempts and batch size are properties (defaults 5 min / 12 / bounded).
3. U4: keep retry + DLT.

Still open (depends on the Courses team, see `02-courses.md` Q4): what happens when Courses discards an unknown or
inactive invitation code. With U3 the student is re-checked until the attempts or the TTL run out; after that they wait
for a `STUDENT_ENROLLED` that may never come.

## Rules that apply here (AGENTS.md)

- **Kafka is a boundary**: do not change a payload or topic without telling the owning team.
- Events go to the outbox in the same transaction as the data change (rule 8).
- Errors are `application/problem+json` with a `type` (rule 2); anti-enumeration (rule 5); nothing is deleted (rule 6).
- English everywhere except user-facing copy (rule 9).
- **Commit messages and PR text carry no tooling attribution** (rule 0): no `Claude-Session:`, no `claude.ai` URL,
  no `Co-Authored-By: Claude`, no "Generated with". Re-read the message before every commit.

## Known limitations / follow-ups

1. The attempt counter is a non-atomic read-modify-write, and a stale reconciler pass could consume a successor
   registration's budget after a re-registration. The proper fix is an atomic INCR or a per-registration key.
2. `users.courses.*` is shared by `CourseClientProperties` and `ReconcilerProperties`; a dedicated prefix would be
   cleaner but would rename documented properties.
3. After the 7-day TTL every `PENDING_COURSE` student is code-less and each tick still pages through all of them;
   persist "gave up" to stop re-scanning.
4. `InvitationCodeStore` duplicates the key format of `RegistrationService.invitationKey` (unify via save/renew
   methods).
