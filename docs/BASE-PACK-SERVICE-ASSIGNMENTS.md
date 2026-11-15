# Base pack service assignments

This note summarizes the service permissions assigned to the existing
system packs. The labels map to the package source as follows: ESTUDIANTE is
STUDENT, PROFESOR is PROFESSOR, GESTOR is GESTOR, and ADMIN is ADMIN. The
explicit ORG_ADMIN system pack inherits ADMIN's permissions plus its existing
organization administration permissions.

From V200 on, a new code reaches these packs through `default_packs` in Compose `registry/services.yml`, with no Users
migration: the startup reconciliation adds each pair once (see `docs/runbooks/permission-catalogue.md`). The platform
edits the packs afterwards from `/api/users/platform/base-packs`. The assignments below are the ones V19x seeded by
hand; their codes now declare the same `default_packs`.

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
| `backoffice.git.write` | ADMIN (ORG_ADMIN inherits it) |
| `backoffice.ingestion.read` | ADMIN |
| `backoffice.llm.write` | ADMIN |
| `backoffice.parameter.read` | PROFESSOR, ADMIN |
| `backoffice.parameters.write` | ADMIN |
| `backoffice.reports.read` | PROFESSOR, GESTOR, ADMIN |
| `backoffice.reports.write` | GESTOR, ADMIN |
| `backoffice.settings.write` | ADMIN |

These Backoffice permissions remain unassigned while their package destination
is unresolved: `backoffice.global-parameters.read`, which keeps its platform
scope. The organization-scoped configuration writes
`backoffice.parameters.write`, `backoffice.settings.write`, and
`backoffice.llm.write` belong to ADMIN; ORG_ADMIN inherits them as the explicit
ADMIN superset.

`backoffice.git.write` is organization-scoped and belongs to ADMIN, with
ORG_ADMIN inheriting it. Its M2M counterpart changed name from
`backoffice.git.global-repository.read` to
`backoffice.git.organization-repository.read`, audience `backoffice-service`;
existing service-client grants are renamed in place by V210, in the same
migration as the pack change. The runbook in
`docs/runbooks/organization-git-permissions.md` documents the pre-deployment
audit, verification and the repair/rollback path; a manual rename is not part of
the normal rollout.

## Notifications and Practical Challenge

- `notifications.moderation.read` remains in PROFESSOR, GESTOR, and ADMIN, as
  specified by the base package matrix.
- `notifications.retention.write` is in ADMIN. `notifications.incident.write` and
  `notifications.appeals.resolve` were retired in V186 (their endpoints no longer exist).
- V186 adds `notifications.chat.clear` and `notifications.chat-directory.read` (STUDENT,
  PROFESSOR, ADMIN) and `notifications.moderation-history.read` (GESTOR, ADMIN).
- `practical-challenge.review-mark.write` is in PROFESSOR and ADMIN.

## Courses

| Permission | Packs |
|---|---|
| `course.attendances.read` | PROFESSOR, GESTOR |
| `course.attendance.self` | STUDENT |
| `course.attendance.write` | PROFESSOR, GESTOR |
| `course.cohort.configure` | PROFESSOR, GESTOR |
| `course.cohort.read` | STUDENT, PROFESSOR, GESTOR, ADMIN |
| `course.cohort.write` | GESTOR, ADMIN |
| `course.content.read` | STUDENT, PROFESSOR, GESTOR |
| `course.content.write` | PROFESSOR, GESTOR |
| `course.course-base.read` | PROFESSOR, GESTOR, ADMIN |
| `course.course-base.write` | GESTOR, ADMIN |
| `course.enrollments.read` | PROFESSOR, GESTOR, ADMIN |
| `course.enrollment.self` | STUDENT |
| `course.enrollment.write` | PROFESSOR, GESTOR |
| `course.groups.write` | PROFESSOR, GESTOR |
| `course.institution.write` | GESTOR, ADMIN |
| `course.progress.self` | STUDENT |

`course.enrollments.read` is the person permission. The M2M scope
`course.enrollment.read` retains its existing name.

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

The Compose snapshot contains 212 person permissions. The person permission
`course.enrollments.read` is distinct from the M2M scope
`course.enrollment.read` in `registry/services.yml`.

Migration V182 added Course attendance and Sandbox assignments. Migration V183
adds the remaining Courses assignments. Migration V184 adds Market, LLM,
Theoretical Challenge, Community audit, and Notifications mail-log permissions.
Migration V186 adds `course.course-base.write` to PROFESSOR so professors can create
subjects, adds the Notifications chat and moderation-history codes, and retires two
Notifications codes. Migration V187 adds `users.directory.read` (staff lookup in
`GET /users` and public profiles) to PROFESSOR, GESTOR, ADMIN and ORG_ADMIN, and takes
`users.users.read` (account administration) out of PROFESSOR; organization overrides,
custom packs and grants are left as they are. Migration V188 adds `course.cohort.write`
to PROFESSOR. Migration V189 gives ADMIN and ORG_ADMIN read-only AI monitoring
(`llm.consumption.read`, `llm.provider.read`, `llm.catalog.read`, `llm.policy.read`),
which are now organization-scoped, and takes the same four reads out of
PLATFORM_SUPER_ADMIN (a platform account cannot hold organization codes); the `*.write`
codes stay platform-only. Migration V190 adds the codes of the endpoints that develop
guarded only by role in Market, Practical and Theoretical, to the packs of the roles those
endpoints already required: `market.auction.bid` and `theoretical-challenge.telemetry.write`
(STUDENT); `market.auction-management.read` and `market.chest.read`/`write` (PROFESSOR, GESTOR,
ADMIN, ORG_ADMIN); `theoretical-challenge.integrity.read`/`write` and `item.export` (PROFESSOR, ADMIN,
ORG_ADMIN); and the PROFESSOR-only `practical-challenge` code-review, grade-adjustment,
regrade, authoring-copilot, git-authorization and bugfix-baseline read/write pairs plus
`correction.requeue`. The resulting Java factory pack counts, including existing Users and
Backoffice permissions, are STUDENT 61, PROFESSOR 142, GESTOR 77, ADMIN 147, ORG_ADMIN 147,
and PLATFORM_SUPER_ADMIN 21.
Migration V193 adds the PROFESSOR-only `practical-challenge.refactoring-baseline.read`/`write`
pair, the twin of the bugfix-baseline pair for the refactoring baseline endpoints develop
guarded by role; PROFESSOR goes to 144.
Migration V194 gates the dashboard aggregates develop added behind roles: `users.stats.read`
(ADMIN, ORG_ADMIN, GESTOR), `accounting.economy.read` (ADMIN, ORG_ADMIN) and
`accounting.cohort-economy.read` (ADMIN, ORG_ADMIN, GESTOR, PROFESSOR), all organization-scoped,
plus `platform.user-stats.read` for PLATFORM_SUPER_ADMIN, the only caller that gets platform-wide
user totals. Counts: PROFESSOR 145, GESTOR 82, ADMIN 150, ORG_ADMIN 150, PLATFORM_SUPER_ADMIN 22.

Migration V195 gates Market's administrator recovery of a failed auction settlement (retry and
cancel, guarded only by the ADMIN role in develop) with `market.auction-settlement.write`,
organization-scoped and granted to ADMIN and ORG_ADMIN only: the course staff keep
`market.auction.write` but not the settlement recovery. Counts: ADMIN 151, ORG_ADMIN 151; the
other packs are unchanged.

Migration V196 gates Courses' organization-wide cohort dashboard (guarded only by the ADMIN and
GESTOR roles in develop) with `course.stats.read`, organization-scoped and granted to ADMIN,
ORG_ADMIN and GESTOR only: PROFESSOR keeps `course.enrollments.read`, which still gates the summary
of one cohort, but not the totals of the organization. Counts: GESTOR 83, ADMIN 152, ORG_ADMIN 152;
the other packs are unchanged.

Migration V197 applies the role-matrix review of develop (B1). Parity: GESTOR gets the write side of the
LLM budget, calibration, golden-set, provider-credential, RAG, rubric and skill codes, which develop's
teacher guards let it use, and PROFESSOR gets `backoffice.reports.write` (report export and templates).
New Courses codes for endpoints that had only roles: `course.surveys.read` (ADMIN, ORG_ADMIN, GESTOR,
PROFESSOR), `course.surveys.write` (ADMIN, ORG_ADMIN, GESTOR), `course.surveys.respond` (STUDENT),
`course.professor-invitation.write` (GESTOR), `course.git-installation.write` and
`course.invitations.write` (GESTOR, PROFESSOR), `course.institution.read` and `course.invitations.read`
(ADMIN, ORG_ADMIN, GESTOR, PROFESSOR). Counts: STUDENT 62, PROFESSOR 151, GESTOR 97, ADMIN 156,
ORG_ADMIN 156; PLATFORM_SUPER_ADMIN is unchanged.

Migration V199 gives the endpoints of five services that had only roles their codes (B1 and C3). ADMIN and
ORG_ADMIN get `roadmap.graph.rebuild`, `engine-challenge.grade-revision.admin`, `backoffice.overview.read`
and `notifications.dead-letter.manage`; ADMIN, ORG_ADMIN and PROFESSOR get `sandbox.execution.read`,
`sandbox.execution.regrade`, `notifications.teacher-panel.read` and `notifications.external-group.manage`;
PROFESSOR also gets `sandbox.statistics.read`; STUDENT and PROFESSOR get `notifications.chat.use`; STUDENT
gets `roadmap.progress.self`. GESTOR gets none of them. Counts: STUDENT 64, PROFESSOR 157, GESTOR 97,
ADMIN 164, ORG_ADMIN 164; PLATFORM_SUPER_ADMIN is unchanged.

Migration V201 gives GESTOR `llm.provider-credential.read`: GESTOR already managed its personal AI keys with
`llm.provider-credential.write`, but the reads of that screen (providers, secret-store status and key list)
answered 403 without the read code. Counts: STUDENT 64, PROFESSOR 157, GESTOR 98, ADMIN 164, ORG_ADMIN 164;
PLATFORM_SUPER_ADMIN is unchanged.

Migration V210 moves `backoffice.git.write` from PLATFORM_SUPER_ADMIN to the
organization administrators. The system-pack pairs are `ADMIN` and `ORG_ADMIN`; the
seeder is additive, so the migration is what removes the platform pair. Counts:
ADMIN 225, ORG_ADMIN 225, PLATFORM_SUPER_ADMIN 17; the other packs are unchanged.
The same migration records the added pairs as first seen and renames the M2M
scope in `service_client_scopes`, with all real-table changes in one explicit
transaction; see `docs/runbooks/organization-git-permissions.md`.

Migration V235 gives GESTOR the theoretical question bank codes `theoretical-challenge.item.read`, `item.write`,
`item.export`, `marketplace.read` and `marketplace.write`. Theoretical-challenge already admits an assigned GESTOR
to the course bank, but the pack held none of them, so a manager's snapshot lacked `item.read` and the front kept the
bank closed. The grant opens no course by itself: Courses and theoretical-challenge still check membership and the
read/write capability of each course on every request. The migration touches only the global SYSTEM `GESTOR` pack
(organization overrides, custom packs and grants keep their sets, so an explicit denial stands) and advances the
access version of the accounts holding it. GESTOR goes to 132 codes; the other packs are unchanged.
