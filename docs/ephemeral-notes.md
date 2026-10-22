# Ephemeral Notes

Person-only endpoints under `/api/users/notes`, using the gateway principal and
the existing account gates. Every response, including errors, is `no-store`.

## Current alignment status: partial, Chat contract blocked

The authorization modes documented below are the existing Notes implementation,
not the authoritative Chat eligibility policy. Academic Notes still adds an
active-cohort barrier; ADMIN Notes scans active local accounts without a Chat
decision. Neither establishes the required equivalence with Chat communication.

The investigated missing-note defect is independently reproducible: AuthService
stores legacy UI roles (`admin`, `student`, `teacher`), while Notes compared them
with canonical uppercase roles. A real admin therefore ignored the feed's author
metadata and silently discarded a returned professor note when no cohort peers
were selected. Notes now reads the same canonical `TokenStoreService.roles()`
source as Chat. This is request/rendering selection, not backend authorization.

### Authoritative Chat source and exact missing capability

In Notifications, `ConversationController` delegates direct-room policy to
`ConversationService` and `ConversationPolicy`; student pairs also pass
`EligibilityService.requireShared`. Teacher/student decisions use
`TeacherStudentRelationshipService` projections. Message authorization adds
`AuthorizationChain`, including `TeacherDirectAuthorizationRule` (historical
relationship and first-professor-message asymmetry) and
`AdminSupportAuthorizationRule` (active support-room membership).

Existing endpoints cannot safely supply a universal Notes decision:

| Chat endpoint | Limitation |
|---|---|
| `POST /api/notifications/chat/directory` | Caller-supplied actor/roles/course facts; offers are not complete message authorization. |
| `POST /api/notifications/chat/conversations` | Actor bound to trusted person identity; creates rooms/audits and requires a support reason. Not a read-only probe. |
| `GET /api/notifications/chat/eligibility/{recipientId}` | Student-pair active-cohort check only; uses the trusted person's header identity. |
| `GET /api/notifications/chat/conversations` | Historical/closed conversations are not proof of current communication permission. |
| `GET /api/notifications/chat/conversations/{roomId}/access` | Membership/phase access does not execute the full message authorization chain. |

The missing capability is a bounded, read-only, M2M-authorized viewer/author
eligibility or batch contract owned by Chat. It must resolve current identities,
roles, active recipients, local relationship projections, existing-room and
directional message rules, and distinguish denied from unavailable decisions.
Gateway `IdentityPropagationFilter` propagates only service identity/scopes for
service tokens, not an on-behalf-of person identity. No safe adapter can infer that
identity from the current person-only endpoints. Forged gateway headers, forwarded
person cookies, side-effectful room creation and copied policy are not substitutes.

Notifications and Gateway changes are outside this task's writable scope. Until
that contract exists, full Chat-aligned discovery and denial coverage remain
blocked. The role/rendering fix does not remove this architectural blocker.

| Method | Path | Contract |
|---|---|---|
| GET | `/api/users/notes` | Own live note plus authorized discovery: academic cohort candidates, or database-authorized ADMIN discovery using `author_role` and `after`. |
| PUT | `/api/users/notes/me` | `{"text":"plain text"}` replaces the caller's note with a fresh UUID and 24-hour lifetime. |
| DELETE | `/api/users/notes/me/{noteId}` | Idempotent 204; atomically deletes only the caller's matching replacement. |

Publication returns `id`, `author_id`, `text`, `created_at`, `expires_at`.
GET returns `notes` (own first), `visibility_partial`, `server_time`, `authors`
and `next_cursor`. Academic discovery returns empty author metadata and no
cursor; it makes no claim that frontend-selected candidates describe every
academic peer. All instants are UTC. Expiration is exclusive. Lifecycle instants
remain on the wire for expiry enforcement, but are not displayed in Notes UI.

Text is stripped, nonblank, markup-free and at most 80 extended Unicode
graphemes (`Pattern` `\X`, Java 21). A defensive 4096 UTF-16-unit bound protects
against pathological combining sequences. Controls and invalid surrogates are
rejected. There are no media, audio, rich-text or attachment fields.

## Academic authority

The client supplies only candidates. Users checks its own active, nondeleted
account records, then asks Courses independently about both the requester and
every candidate using the existing individual-membership endpoint:

`GET /api/course/course-cohorts/{cohort}/membership?user_id={person}`

It reuses `ServiceTokenProvider`, audience `course-service` and scope
`course.enrollment.read`. No user identity is impersonated. Courses' current
controller explicitly permits this scope on individual membership; its resolver
requires active assignment or active VALIDATED enrollment. Notes additionally
requires cohort lifecycle `ACTIVE`, `can_read: true`, and STUDENT or PROFESSOR
with `can_write: true`. Read-only professors, GESTOR and elevated global roles
do not create academic Notes visibility. GESTOR accounts retain own lifecycle;
ADMIN accounts have the separately authorized discovery path below.

The maximum per request is one cohort and twenty peers; repeated UUIDs are deduplicated.
Academic calls have a 500 ms connect/read timeout and a three-second budget for
starting checks. No further check starts after the budget. Failed checks cannot
authorize anyone; `visibility_partial` flags unavailable checks or budget
exhaustion. Previously verified peers can remain in a partial response. Denied
membership silently excludes a candidate. Own lifecycle does not call Courses.
There is no membership cache that could retain withdrawn access.

### Progressive frontend discovery

The Chat panel traverses its existing selected-cohort roster as stable,
deduplicated candidate windows of at most twenty UUIDs. There is no global
twenty-person frontend ceiling, author registry or Redis scan.
Users remains the authority for every candidate in every window.

An initial or subsequent interaction inspects at most two windows, sequentially,
and reveals at most ten additional live external notes. The own-note slot is
separate. Sparse discovery stops after that bounded work until another
interaction. A small response buffer avoids refetching candidates; expired,
duplicate and unrequested authors are excluded. Exhaustion stops further reads.

Near-end horizontal scrolling and a keyboard/touch-accessible load-more button
share a single-flight guard. A later failure retains displayed notes and retries
the failed window on explicit retry. Close, account/scope changes and destruction
cancel or invalidate reads. Existing own-mutation revisions protect confirmed
publication/deletion from older responses. This discovers notes only among the
available cohort roster, not all academically related people on the platform.

## Administrator authority and filters

Users reads the requester's current, active database account role. Only ADMIN
may use `author_role` (`ALL`, `ADMIN`, `PROFESSOR`, `STUDENT`, `GESTOR`) and the
optional UUID `after` cursor. Header role claims cannot grant this access.
Non-admin requests with either parameter fail with typed 403; their existing
cohort checks remain unchanged. An ADMIN read defaults to `ALL` and rejects
cohort/peer parameters instead of mixing authorization modes.

`NotesAuthorRepository` performs keyset discovery over active, nondeleted account
IDs, excluding the requester and filtering the selected role in SQL. Each query
is limited to 21 rows: at most 20 candidates plus one lookahead. One bounded
Redis MGET reads those 20 candidates and the own note. `next_cursor` identifies
the last inspected candidate only when a further account exists; it is null at
exhaustion. Accounts without live notes can produce sparse or empty windows.
There is no Redis scan, note history, author index or new endpoint.

The response includes minimal identity metadata (`user_id`, `name`, `role`) only
for returned live external-note authors. No email, profile fetch or contact data
is exposed. The own note remains a separate management slot in every response.
The frontend hides its preview when the selected role excludes ADMIN.

The existing Chat filters drive this same query: Todos/All requests `ALL`,
Admins requests `ADMIN`, and Profesores/Professors requests `PROFESSOR`. No
Notes-only filter UI is added. The same ten-note reveals, two-window action
budget, cancellation, retry and expiry protections apply to admin discovery.

## Compact Notes presentation

Notes use a compact horizontal track with circular kit avatars, fixed three-line
speech-bubble previews in `--fs-micro`, and concise names. The bubble overlaps the
avatar's upper edge; the full note remains available in the inline viewer.
Avatars use the public kit `md` variant; no kit internals are overridden.
The strip reveals ten notes at a time using horizontal continuation and an
accessible load-more control, with bounded server windows rather than totals.

The first activation of an own tile opens a focused editor immediately, prefilled
with the confirmed text or empty for a new note. Publish/Update and conditional
Delete share that editor. Enter or Shift+Enter submits once, except during IME
composition; pending mutations are single-flight. Escape or the translated close
icon immediately discards an unsubmitted draft, restores tile focus and preserves
the parent Chat panel. Pending requests cannot be concealed by dismissal. No
discard confirmation, separate Edit step, lifecycle timestamp or extra own viewer
is rendered. Deletion is immediate, as explicitly accepted for this feature.

The frontend normalizes pasted whitespace and extracts visible text from inert
markup before sending the mutation. The counter and validation use the same
effective text and 1–80 extended-grapheme bound, retaining the 4096-code-unit raw
guard. Invalid interaction uses the kit's error border and compact counter;
server/network failures retain the draft and localized feedback. Backend
validation remains authoritative: its existing markup regex can reject ambiguous
letter comparisons such as `a < b > c`, which the frontend preserves as text.

An external tile's first native activation immediately reads it. A second
activation of that same selected live note requests Chat, with no timing window,
double-click handler or delayed selection. Keyboard/touch use the same sequence.
Own notes never expose a self-chat action. Expiry and current identity/scope are
rechecked at interaction time; the strip has no background polling timer.

The external Chat action emits through the smart Notes container to the panel's existing
`openResult` / `ChatPanelDataService.openWith` path. Known conversations are reused
without a create request; otherwise the existing server-authorized get-or-create
command is used. There is no Notes-specific Chat endpoint or copied authorization
policy. Opening is single-flight; changing account, canonical role, cohort,
filter, panel/list visibility, search or appeals invalidates the pending scope,
cancels the subscription and prevents late navigation/errors. Server denials use
the existing translated Chat error and leave the Notes viewer available.

### Wire-contract compatibility

GET returns the raw bounded `Feed` object (`notes`, `visibility_partial`,
`server_time`, optional `authors` and `next_cursor`); PUT returns a raw `Note`;
DELETE returns 204 without a body, including stale/expired identifiers. The
frontend's shared case interceptor maps wire snake_case to application camelCase.
This is a known variance from the frontend's generic `ApiResponse<T>` /
`PaginatedResponse<T>` convention, not an assertion of compliance with it. Both
sides retain the same accepted cursor contract: wrapping just one side or
inventing page totals would break compatibility. Errors remain the shared typed
`application/problem+json` contract; all Notes responses are `no-store`. OpenAPI
explicitly documents 200/204, 429 with `Retry-After`, and typed 503 responses.

## Ephemeral storage and failures

`notes:v1:author:{uuid}` is one Redis string, atomically replaced with native
24-hour TTL. A UUID prefix and a Lua compare/delete protect against stale-tab
deletion. Reads are one bounded MGET, never KEYS/SCAN. Redis expiration needs no
scheduled cleanup, SQL row, history, index or event. UTC read-time filtering also
removes notes at the expiration boundary.

Separate atomic Redis fixed-window budgets allow 30 reads and 10 combined
publish/deletes per person per minute. Rate keys expire natively. 429 uses the
existing typed problem and `Retry-After: 60`. Redis failures fail closed with
503, type `https://tpi.utn.frc/errors/notes-unavailable`, code
`USERS_NOTES_UNAVAILABLE`. Validation and access failures reuse existing typed
problems. There are no Notes notifications, Kafka messages or WebSocket events.

## Verification boundary

`NoteTextTest`, `NotesServiceTest`, `CourseNoteMembershipClientTest`,
`RedisNoteStoreTest`, `RedisNoteStoreIT` and `NotesControllerIT` cover Unicode limits, individual
authorization, local HTTP wire handling/timeouts, real Redis TTL/replacement/
conditional deletion/rate limits, and Spring security/MVC against real account
and Redis stores. HTTP stubs and MockMvc are automated component/contract tests,
not a deployed cross-service end-to-end validation.

### Executed verification (2026-10-21)

The focused Notes, architecture and error-contract command passed 60 tests
(44 Notes tests and 16 existing architecture/error-contract tests), without
failures, errors or skips:

```sh
mvn -B -Dtest=NoteTextTest,NotesServiceTest,CourseNoteMembershipClientTest,RedisNoteStoreTest,RedisNoteStoreIT,NotesControllerIT,ArchitectureTest,ApiExceptionCodeTest,ErrorCodeCatalogTest test
```

The final `mvn -B verify` passed Checkstyle, PMD, architecture and all Notes
tests. Its unit phase ran 1302 tests with no failures or errors and four skips.
Its integration phase ran 1228 tests with nine failures, no errors and one skip:
four in `InvitationRegisterIT`, four in `TermsOfServiceIT` and one concurrent
registration assertion in `RegistrationIT` (a MySQL deadlock exception).

A separate clean worktree at develop commit
`448c5f2cefea3c0b824984f2cb32fab09926dfa6` reproduced the four invitation
failures during full verification. The Terms and registration suites passed
subsequent focused runs on both clean develop and the feature working tree
(54 tests on each). Their intermittent full-suite failure causes remain
unresolved; full repository verification is not green.

### Earlier frontend setup attempt (superseded)

Frontend `npm ci` failed with GitHub Packages 403: the available token lacks
the required package scope. `check:ui-kit` passed at the existing baseline;
`verify`, `check:tokens` and `ui:review -- chat` could not complete without the
installed dependency. `check:fast` also encountered unavailable Git or
unrecognized repository metadata in the fallback Node container. No Angular
tests, production build, browser or manual validation were performed.

Frontend integration is blocked until the authorized environment can install
`@2026-p4-fe/ui@0.10.0` and inspect its installed declarations. The active target
is `ChatPanelPageComponent`'s normal list branch, above `ChatPanelListComponent`.
The enclosing popover keeps that page mounted: refreshing must follow actual
`ChatPanelStateService.isOpen` transitions, not construction. R01–R04 frontend
regression coverage and the UI/a11y review remain outstanding.

### Isolated integration and pagination verification (2026-10-21)

The existing installed UI kit is now available and its declarations were
inspected. The isolated `tpi-notes-v2` Compose project runs current Users sources
and the live frontend source tree with real gateway authentication, private
application ports and fresh namespaced volumes. This supersedes the frontend
setup blocker above; authenticated browser acceptance remains manual.

The current focused backend verification passed Checkstyle, PMD and 60 tests
(50 unit/architecture/error-contract tests and 10 integration tests):

```sh
mvn -B verify -Dtest=NoteTextTest,NotesServiceTest,CourseNoteMembershipClientTest,RedisNoteStoreTest,ArchitectureTest,ApiExceptionCodeTest,ErrorCodeCatalogTest -Dit.test=NotesControllerIT,RedisNoteStoreIT
```

Focused frontend regressions cover traversal of 125 external authors, ten-note
reveals, bounded sparse discovery, buffering, duplicate/expired filtering,
single-flight loading, failed-window retry, cancellation, own-mutation races,
stable tile/scroll identity, translated controls and draft preservation.

The final frontend suite passed all 1111 test files: 15863 passing tests,
one expected failure and three todos, including all 57 Notes tests. Changed-file
checks, UI-kit/token baselines, commit checks, 85 UI-review harness tests and
five mock-contract tests passed. The PR UI review found no new findings, and
the scoped Impeccable source detector returned no findings. Browser, touch,
screen-reader and visual acceptance have not been performed.

`npm run verify` remains blocked by the unchanged admin ingestion-monitor page's
`generic-back-link` violation in `scripts/check-back-links.mjs`. Lint completed
with zero errors and 97 existing warnings before that check. The remaining
verification stages were executed separately; quality baselines were not changed.

### Notes refinement verification (2026-10-21)

The focused backend `verify` command above now passes 62 tests (50 unit and 12
integration tests), Checkstyle and PMD. New real MySQL/Redis MVC coverage verifies
all-role ADMIN discovery across cursors, role filtering, exclusion of inactive
accounts, database role authority, rejected non-admin filter/cursor attempts and
unchanged no-store behavior.

The focused frontend Chat command passes all 50 files and 733 tests, including
61 Notes tests. It covers admin server cursors, ten-note buffering, role-filter
cancellation/retry, demotion back to cohort authorization, minimal own-note
actions, hidden lifecycle/helper copy, standard close controls, draft preservation
and existing Chat integration. These are automated checks, not browser, login,
OTP, touch, screen-reader or visual acceptance.

### Earlier role/discovery investigation verification (2026-10-21)

Before implementation, the focused session/component/strip command ran 50 tests:
41 passed and nine failed as expected. Failures reproduced the real lowercase
admin dropping a returned professor note without a cohort, legacy student/teacher
discovery dropping candidates, the admin identity/filter rendering defect, and
the absent grapheme-adaptive preview sizes. Existing tests had uppercase UI-role
fixtures that masked the authentication mismatch.

After the fix, all 50 Chat files and 742 tests pass, including 70 Notes tests.
The same focused backend verify command passes 50 unit/architecture/error tests
and 12 real MySQL/Redis integration tests, with Checkstyle and PMD. These backend
tests validate the existing Notes modes, not the missing universal Chat contract.
Full Chat-policy equivalence must not be inferred from these passing tests.

Final strip verification passes all 12 tests after the stylesheet naming check.
Changed-file checks, UI-kit/token checks, commit checks, 85 UI-review harness tests
and five mock-contract tests pass. PR UI review and the one final scoped
Impeccable detector report no new findings. Aggregate `npm run verify` still
stops at the unchanged ingestion-monitor back-link violation after zero lint
errors, 97 baseline warnings, formatting and overlay-focus checks.

Only `webapp` was restarted for this investigation, at
`2026-10-21T19:51:49Z`; it is healthy. Users, Notifications, Courses and Gateway
retain their previous container identities and start times. At
`http://localhost:3000`, `/` and `/healthz` return 200; the served `main.js`
contains the canonical Notes role selection, all three adaptive preview classes
and the token-based avatar overlap. Its SHA-256 is
`86dc2cb9a9c3dafb3b60912699487d9285d1d10fe0b969fdea3b664dd9409338`.
Unauthenticated Notes access returns 401 Problem Details. A read-only Redis TTL
check confirms the investigated professor's note remains live without reading
its text. No person login or browser acceptance was performed. The missing
Chat-owned eligibility contract still blocks full authorization alignment.

### Cleanup, compact UI and Chat navigation verification (2026-10-21, latest)

The complete Notes audit traced controller/DTOs, database account queries,
membership checks, Redis scripts/TTL/rate limits, cache/security/error integration,
frontend models/logic/resource state, panel integration, translations and tests.
Two frontend redundancies were removed: the write-only request version/counter,
and serialized context comparison already expressed by scope/enabled changes.
Fresh request objects still trigger resource reads. All 42 session/logic tests
passed immediately after this isolated simplification.

No backend production cleanup was justified. Wire timestamps support ordering and
expiry; the feed overload is exercised by service callers/tests; the membership
client's test constructor and the framework-discovered cache filter are live.
Redis compare/delete and throttling scripts, typed errors, no-store headers,
server-clock expiry, owner-revision race protection, cancellation, buffering and
bounded incremental discovery remain required. No feature file or translation
key was demonstrated to be dead, so none was deleted. Backend source and tests
were not modified in this cleanup phase.

Baseline: six focused Notes/panel files passed 134 tests. Before implementation,
the four changed UI/panel test files ran 114 tests: 86 passed and 28 failed on the
new expected behavior, without compilation failures. After implementation, all
114 pass, including real click/click/double-click sequences through the actual
panel/data/state path, existing-room reuse, one authorized command, no transient
viewer, keyboard/touch action, timer cleanup, denial and stale-scope cancellation.
The complete Chat plus dictionary command passes 51 files and 766 tests (764 Chat,
including 80 Notes tests, plus two dictionary tests):

```sh
taskset -c 0-3 npm test -- --include=src/app/features/chat/**/*.spec.ts --include=src/app/core/i18n/dictionaries.spec.ts
```

The focused backend `verify` command above passes 50 unit/architecture/error tests
and 12 real MySQL/Redis integration tests, Checkstyle and PMD. Final changed-file
checks pass without new warnings. UI-kit/token checks and commit checks pass;
85 UI-review harness tests and five mock-contract tests pass. The one final scoped
Impeccable detector returns `[]`. PR UI review reports no new blockers and one
nonblocking UI-080 false positive: its parser treats Angular's non-rendered `@let`
declaration as literal text. Aggregate `npm run verify` reaches the unchanged
ingestion-monitor back-link violation after zero lint errors, 97 baseline
warnings, full formatting/style checks and overlay-focus coverage. No quality
baseline or unrelated checker/component was changed.

Manual browser, authenticated, visual, responsive, touch and screen-reader
acceptance remains pending. This phase does not solve the missing Chat-owned
Notes eligibility contract documented at the start of this document.

Runtime update: only the existing `webapp` container was restarted, at
`2026-10-21T22:14:46.882940728Z`, using its live source bind mount and `ng serve`
configuration. It is healthy at `http://localhost:3000`; `/`, `/healthz` and
`/main.js` return 200. The served JavaScript includes the pointer-delay and
double-click handlers, shared Chat navigation, subscription cancellation, compact
tile sizing, dynamic overlap and accessible viewer action. The fetched English
and Spanish dictionaries include both new action/author-label keys. Served
`main.js` is 1,917,975 bytes with SHA-256
`d9edeb2a463a6f6d4347e09e2a0d84ae389b79938f760f0eb2565b9f280de217`.
All 24 project container identities are unchanged; only the webapp start time
changed. Other long-running services retain their prior start times and health;
completed one-shot initialization containers remain exited successfully. No
Users rebuild/restart, Compose changes or data-volume operations were needed.
