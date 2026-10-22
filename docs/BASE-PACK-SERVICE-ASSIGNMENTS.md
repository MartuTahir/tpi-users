# Base pack service assignments

This note summarizes the service permissions assigned to the existing
system packs. The labels map to the package source as follows: ESTUDIANTE is
STUDENT, PROFESOR is PROFESSOR, GESTOR is GESTOR, and ADMIN is ADMIN. The
explicit ORG_ADMIN system pack inherits ADMIN's permissions plus its existing
organization administration permissions.

## Engine Challenge

| Permission | Packs |
|---|---|
| `engine-challenge.attempt-queue.read` | PROFESSOR, GESTOR, ADMIN |
| `engine-challenge.attempt.annul` | PROFESSOR, ADMIN |
| `engine-challenge.attempt.grade` | PROFESSOR, ADMIN |
| `engine-challenge.attempt.read` | STUDENT, PROFESSOR, ADMIN |
| `engine-challenge.attempt.reverse` | PROFESSOR, ADMIN |
| `engine-challenge.attempt.write` | STUDENT |
| `engine-challenge.challenge.copy` | PROFESSOR, ADMIN |
| `engine-challenge.challenge.read` | PROFESSOR, GESTOR, ADMIN |
| `engine-challenge.challenge.write` | PROFESSOR, GESTOR, ADMIN |
| `engine-challenge.course-attempt.read` | PROFESSOR, ADMIN |
| `engine-challenge.grade-roster.read` | PROFESSOR, GESTOR, ADMIN |
| `engine-challenge.grade.read` | STUDENT, PROFESSOR, GESTOR, ADMIN |
| `engine-challenge.marketplace.read` | PROFESSOR, GESTOR, ADMIN |
| `engine-challenge.marketplace.share` | PROFESSOR, ADMIN |
| `engine-challenge.my-attempt.read` | STUDENT |
| `engine-challenge.node-attempt.read` | STUDENT, PROFESSOR, GESTOR, ADMIN |
| `engine-challenge.outbox.purge` | ADMIN |
| `engine-challenge.outbox.read` | ADMIN |
| `engine-challenge.progress.read` | STUDENT, PROFESSOR, ADMIN |

## Backoffice

| Permission | Packs |
|---|---|
| `backoffice.alerts.read` | PROFESSOR, GESTOR, ADMIN |
| `backoffice.alerts.write` | ADMIN |
| `backoffice.audit.read` | PLATFORM_SUPER_ADMIN |
| `backoffice.csat.read` | PROFESSOR, ADMIN |
| `backoffice.ingestion.read` | ADMIN |
| `backoffice.llm.write` | ADMIN |
| `backoffice.parameter.read` | PROFESSOR, ADMIN |
| `backoffice.parameters.write` | ADMIN |
| `backoffice.reports.read` | PROFESSOR, GESTOR, ADMIN |
| `backoffice.reports.write` | GESTOR, ADMIN |
| `backoffice.settings.write` | ADMIN |

These Backoffice permissions remain unassigned while their package destination
is unresolved: `backoffice.git.write` and
`backoffice.global-parameters.read`. Both keep their platform scope, with no
destination decided. The organization-scoped configuration writes
`backoffice.parameters.write`, `backoffice.settings.write`, and
`backoffice.llm.write` belong to ADMIN; ORG_ADMIN inherits them as the explicit
ADMIN superset.

## Notifications and Practical Challenge

- `notifications.moderation.read` remains in PROFESSOR, GESTOR, and ADMIN, as
  specified by the base package matrix.
- `notifications.incident.write` and `notifications.retention.write` are in
  ADMIN.
- `practical-challenge.review-mark.write` is in PROFESSOR and ADMIN.

## Courses

| Permission | Packs |
|---|---|
| `course.attendance.read` | PROFESSOR, GESTOR |
| `course.attendance.self` | STUDENT |
| `course.attendance.write` | PROFESSOR, GESTOR |

## Sandbox

| Permission | Packs |
|---|---|
| `sandbox.pipeline-target.read` | PLATFORM_SUPER_ADMIN |
| `sandbox.pipeline-target.write` | PLATFORM_SUPER_ADMIN |
| `sandbox.target-assignment.read` | PROFESSOR, ADMIN |
| `sandbox.target-assignment.write` | PROFESSOR, ADMIN |

The `backoffice.parameter.read` person permission is singular. Migration V176
renames old pack items and direct grants while retaining each user's pack
assignment rows and preserving DENY when old and new grant rows both exist. The
M2M scope `backoffice.parameters.read` remains plural and unchanged.

The Compose snapshot contains 157 person permissions. It has no code collision
between any of those permissions and the 37 distinct M2M scopes in
`registry/services.yml`.

Migration V182 adds the Course attendance and Sandbox assignments to packs that
already exist. The resulting Java factory pack counts, including the existing
Users permissions and the three organization-scoped Backoffice writes, are
STUDENT 41, PROFESSOR 92, GESTOR 50, ADMIN 110, ORG_ADMIN 110, and
PLATFORM_SUPER_ADMIN 17.
