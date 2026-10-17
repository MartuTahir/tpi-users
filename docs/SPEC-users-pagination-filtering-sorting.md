# Users pagination, filtering and sorting

**Status:** finalized implementation contract; verification evidence is recorded below.
**Original implementation baseline:** `develop`, `c4fc3d5e8bed63d25a021ad9dc2577bcfc5c7b78`.
**Original integration baseline:** `origin/develop`, `0bafc7d35e79d6718f8835d6f50495c58a13b642`.
**Branch:** `feature/users-pagination-filtering-sorting`.
**Source:** `SPEC-tpi-users-paginacion-busqueda-filtros-ordenamiento.md`.

## 1. Objective and boundaries

Provide database-side collection filtering, counting, deterministic ordering and
pagination without changing legacy arrays or the population accessible to callers.
This is a backend-only feature. Roles, permissions, scopes, authentication, JWTs,
account gates, role management and course eligibility are outside its scope.
New routes reuse both the existing controller authorization and persisted-actor
checks. No client-controlled role filter is provided. M2M directory APIs are unchanged.

The backward-compatibility audit and frontend consumer evidence are recorded in
[the compatibility audit](AUDIT-users-pagination-backward-compatibility.md).
Mutations, individual resources, registration and identity-enrichment APIs are unchanged.

## 2. Final routes and wire format

| Route | Response | Default size | Compatibility |
|---|---|---:|---|
| `GET /api/users` | Complete existing directory array | N/A | Unchanged population and newest-first ordering |
| `GET /api/users/whitelist` | Existing `WhitelistPageResponse` | 10 | Add optional search, dates and sort |
| `GET /api/users/whitelist/requests` | Complete existing request array | N/A | Add nullable `resolved_at`; no truncation |
| `GET /api/users/paged` | Flat page of existing `UserListItemResponse` | 20 | Additive; original directory stays an array |
| `GET /api/users/whitelist/requests/paged` | Flat page of request rows | 20 | Additive; original request queue stays an array |
| `GET /api/users/whitelist/requests/summary` | Counts by persisted state plus total | N/A | Same access checks and filters as request pages |
| `GET /api/users/me/access-history` | Existing own-history page including retention | 10 | Optional dates and locations; never returns IP |
| `GET /api/users/auth/sessions` | Complete existing own-session array | N/A | Unchanged; pagination is deferred |

Multi-word **JSON response fields are snake_case**, as in existing DTOs:

```json
{"content":[],"page":0,"size":20,"total_elements":0,"total_pages":0}
```

Query parameter names are case-sensitive camelCase, as listed below. The source's
camelCase JSON example is adapted to the actual repository contract. There is no
`data/pagination/success` envelope. Request rows gain additive `resolved_at`, null
for pending and expired requests; existing properties and the legacy array remain.

## 3. Common validated query contract

- `page`: zero-based integer, default 0; negative values and offsets greater than
  `Integer.MAX_VALUE` are validation errors.
- `size`: positive integer. Existing whitelist/history remain 1–100. New page
  routes use configurable `users.pagination.default-size` (20) and
  `users.pagination.max-size` (100), constrained to `1 <= default <= max <= 100`.
  `QueryPaging.LEGACY_SIZES` centralizes the historical default 10 / maximum 100
  for filtered and unfiltered legacy requests. Configuration applies only to new
  routes: for example, default 8 / maximum 12 does not reject legacy size 100.
  Strict parsing validates size before page sign/offset, calculating offsets in `long`.
- `sort`: one public key from the endpoint allowlist; default `createdAt`, supplied
  explicitly by directory, whitelist and request queries. History explicitly uses
  `loggedInAt`. The declared default must exist in the allowlist; adding another
  mapping cannot implicitly change endpoint defaults.
- `direction`: `asc` or `desc`, case-insensitive; default `desc`.
- Unique `id` is the final ordering key, in the same direction as the selected
  sort. History keeps `loggedInAt DESC, id DESC` and does not accept custom sort.
- Page 0 of an empty filtered collection succeeds with zero totals. Any later
  page outside the filtered total-page range returns HTTP 400.
- In strict processing, scalar parameters may appear once. Categorical parameters
  allow repeated or comma-separated values, with OR within a field and AND between
  fields. Missing status or one entirely blank value means no category selection.
  Valid duplicates are deduplicated in first-seen order; only real domain states
  can be selected. Unknown/case-mismatched states and empty list tokens (leading,
  trailing or consecutive commas, or blank repeated occurrences) are rejected.
  The combined raw budget is 255 characters, including separators between repeated
  occurrences, before trimming or deduplication. Excessive blank input is invalid too.
  These value semantics never change key-presence-based strict-mode selection.
  Unknown parameters are rejected on enhanced
  query contracts when opted into, and always on new routes, including `role`,
  arbitrary property paths and `ip`. The legacy selection rule below takes precedence.
- Text is trimmed and consecutive whitespace is collapsed. Blank text means no
  filter. `q`, `email` and `city` use literal contains; `%`, `_`, and the LIKE
  escape character are escaped. Backslash is literal too. Maximum text length:
  `q` 200, `email` 255, `legajo` 20, `city` 100.
- Database collation is `utf8mb4_0900_ai_ci`: searches and text sorts are
  case/accent insensitive; there is no browser-locale ordering guarantee.
- Dates are ISO-8601 UTC timestamps with `Z` or explicit zero offset, never
  local dates or nonzero offsets. Ranges are `[from,to)` and require `from < to`
  when both bounds are supplied. Malformed dates and enums return validation errors.
- Count and content use identical predicates before database offset/limit.
- Errors follow existing HTTP 400 `application/problem+json`, type `validation`,
  with parameter-attributable details and no sensitive values.
- Stable offset ordering does not provide an immutable snapshot across requests
  when rows are concurrently inserted, removed or updated.

### Compatibility qualification

Legacy directory, request and session arrays remain complete even if page/filter
keys are sent to their unchanged handlers; those keys are still ignored there.
Whitelist and own history were already paginated on `develop`: absent or blank
`page`/`size` retain page 0 and size 10 through their original service paths.
Without any new key, both endpoints ignore unknown parameters, including repeated
ones, and preserve the original Spring binding of absent, blank or repeated
`page`/`size`, along with ordering, fields, nulls, totals, errors and visibility.

The presence of **any** new key selects strict processing, even if its value is blank:
whitelist uses `email`, `createdFrom`, `createdTo`, `sort`, `direction`; own history
uses `loggedFrom`, `loggedTo`, `country`, `city`. In that flow unknown keys and
repeated scalars are rejected, and all existing format, range and limit checks apply.
For example, `/whitelist?page=0&size=10&_=123456` keeps legacy behavior, but
`/whitelist?email=&_=123456` returns a validation error. Newly supported keys now
have defined filtering/validation behavior rather than being ignored.
New paginated routes are opt-in; no legacy array is capped or wrapped.

## 4. Whitelist

Filters: `email`, `createdFrom`, `createdTo`.
Sort keys: `createdAt`, `email`.
Default: `createdAt DESC, id DESC`.

Search covers the entire currently accessible nondeleted collection, not the
first 100 records. ADMIN and GESTOR access and GESTOR's existing row visibility
are preserved. POST duplicate checks and the active-email unique constraint
remain the authority under races. No separate existence endpoint is introduced.

Invitation metadata continues to use the existing live-invitation lookup for
each returned entry. Invitation state and expiry filters are deferred: selecting
which historical/current invitation defines those predicates needs an agreed
domain contract and a join/batch query design. They must not be approximated by
filtering a page in memory.

## 5. Directory

Filters: `q`, `legajo`, `status`, `createdFrom`, `createdTo`.
`q` is contains on email OR full name, using the normalized entire phrase; it is
not independent token matching or prefix search. Criteria uses
`COALESCE(firstNames, '') + ' ' + COALESCE(lastNames, '')` defensively. Both actual
MySQL columns remain `NOT NULL` (V1 and the entity contract); nullable fixtures
would violate the schema and are not manufactured by weakening constraints.
MySQL integration tests verify that constraint and non-null partial/full names,
email, case/accent-insensitive matching and literal LIKE escaping.
`legajo` is exact, case/accent insensitive under database collation; null legajos
never match a supplied value. No additional email/name-specific keys are needed.
`status` accepts PENDING_EMAIL, PENDING_COURSE, ACTIVE, DEACTIVATED.
Deactivated users normally have `deleted_at` and therefore remain excluded.
No status filter can expand the existing visibility.

Sort keys: `createdAt`, `email`, `status`, `name`.
`name` orders first names, then last names, then ID. Status sorts lexically by its
persisted enum string, not a frontend lifecycle rank. Default is newest first.

ADMIN sees every nondeleted account. GESTOR/PROFESSOR see nondeleted accounts in
their existing staff subset. Other persisted actor roles remain denied. The
baseline contains no ACTIVE-only predicate; the old documentation's claim is
not adopted as a new visibility rule. Projection is exactly the existing row
(including its existing legajo, email, role and account-status fields).

## 6. Whitelist requests

Filters: `email`, `status`, `createdFrom`, `createdTo`, `expiresFrom`, `expiresTo`,
`resolvedFrom`, `resolvedTo`, `requestedBy` (canonical UUID).
Status accepts PENDING, APPROVED, REJECTED, EXPIRED. These are persisted states:
an overdue PENDING row stays PENDING until the domain expiration process runs.
Expiration does not set `resolved_at`; approval/rejection do. Resolution ranges
exclude null timestamps. Nullable resolution sorting follows MySQL: null first
ascending and last descending.

Sort keys: `createdAt`, `email` (mapped to requested email), `status`, `expiresAt`,
`resolvedAt`. Default `createdAt DESC, id DESC`.

Summary accepts the same filters, but no page/size/sort/direction. It returns:

```json
{"total_elements":0,"pending":0,"approved":0,"rejected":0,"expired":0}
```

One database `GROUP BY status` uses the same `RequestQuery` predicate as the page
and fills absent states with zero. Counts use the complete matching dataset including
an optional status filter, not only the current page. ADMIN/GESTOR and persisted
actor checks are unchanged; no additional audience gets a summary privilege.
`ReviewerAuthorization` is injected into request and whitelist services. It loads
one nondeleted persisted ADMIN/GESTOR actor and returns it for reuse; missing,
deleted and other-role actors retain `access-denied` semantics. Controller checks,
row visibility and role-specific invitation policies remain independently enforced.

## 7. Own access history

Filters: `loggedFrom`, `loggedTo`, `country`, `city`.
Country is a valid ISO-3166 alpha-2 code, normalized uppercase, exact match.
City is literal contains. Unknown (null) locations appear with no corresponding
filter and do not match a supplied country/city; there is no new unknown sentinel.
Existing page defaults, ordering, `retention_days`, deletion/purge process,
person-only restriction, account gates and owner isolation remain unchanged.
No IP field or filter is added. The administrator history route is unchanged.

## 8. Sessions and performance

Session pagination is conditional. Redis currently indexes sessions by absolute
expiration, while display order is last activity, null last. There is no hard
cardinality cap. Limiting that expiration index cannot correctly page last use.
The existing complete list and global revocation commands must remain complete.
No production cardinality distribution is inferred from test fixtures. A new
last-use index or storage contract is outside this pagination delivery; verify
storage and automated session regressions and record the deferral below.

Use existing Spring Data JPA pagination with typed, endpoint-specific predicates
and fixed reviewed sort mappings. No arbitrary query language or framework change.
Substring searches may scan eligible rows; prefix indexes do not make them indexed
searches. Evaluate representative MySQL EXPLAIN output before adding migrations;
do not add speculative indexes. Joins must not inflate counts. Invitation reads
remain bounded by the page size, but their existing N+1 cost remains documented.

## 9. Representative requests and frontend migration

```http
GET /api/users/whitelist?email=outside-first-100&size=8&sort=email&direction=asc
GET /api/users/paged?q=Ana%20Maria&status=ACTIVE,PENDING_EMAIL&page=0&size=8&sort=name&direction=asc
GET /api/users/paged?legajo=12345&createdFrom=2026-01-01T00:00:00Z
GET /api/users/whitelist/requests/paged?status=PENDING&email=utn&page=0&size=20
GET /api/users/whitelist/requests/summary?status=PENDING
GET /api/users/me/access-history?loggedFrom=2026-10-01T00:00:00Z&country=ar&city=Cordoba
```

Frontend integration is a separate task:

| Consumer | Migration |
|---|---|
| Whitelist administration | Replace first-100 cache search with server `email`; keep page size 8 |
| Users administration | Use `/paged`, server filters/sort/counts; convert URL's one-based page to zero-based API |
| Request administration | Use `/requests/paged`; fetch summary for complete tab counts; show `resolvedAt` after case conversion |
| Profile pending badge | Query `/requests/summary?status=PENDING` under existing access checks |
| Course/support/chat selectors | Migrate independently; retain selected identities across pages; no inferred eligibility change |
| Own history panel | Send optional date/location parameters while preserving retention and privacy |

Response casing interceptors do not convert query names. Remove legacy fixed-role
filter assumptions during the separate configurable-permissions frontend work.
Debounce/cancel searches, reset page on filter changes, requery after mutations,
recover from a stale out-of-range page, and retain selection independently of page.
All consumers must migrate before any future removal of legacy arrays.

## 10. Acceptance and verification record

Mandatory tests cover page defaults/bounds/overflow, empty and out-of-range pages,
combined filters, literal wildcards and whitespace, dates, invalid/unknown keys,
stable ID ties, filtered counts, visibility, legacy shapes and snake_case DTOs.
Whitelist search must find an older matching entry beyond the first 100 records.
Request pages and summaries must agree across all persisted states and timestamps.
History tests must prove owner isolation, retention metadata and absence of IP.
Use repository MySQL 8.4 Testcontainers, not H2. Run each meaningful test RED before
production changes, GREEN after minimal behavior, then affected regressions after
refactoring. Do not weaken assertions or skip tests. Finally run `./mvnw clean verify`.

### 10.1 Executed Red–Green–Refactor evidence

The following implementation record was inherited from the original feature
commit and describes 2026-10-14, UTC. It is historical evidence, not a rerun on the
integrated branch. Current verification is recorded in section 10.9.

| Unit | Executed RED | GREEN and refactoring/regressions |
|---|---|---|
| Whitelist | 10 intended failures: search/date/sort ignored; invalid keys returned 200 | First GREEN 09:00; final refactor 09:04, including `WhitelistPaginationTest` and `WhitelistPaginationIT` |
| Directory | 09:06, 19 failures: additive route returned 405 | GREEN 09:12; refactor 09:14 with existing `UserDirectoryServiceTest` |
| Requests | 09:16, 22 failures: additive routes returned 405 | GREEN 09:19; refactor 09:20 with role, expiration and whitelist-page regressions |
| Own history | 09:23, 13 intended failures out of 14: ignored filters and invalid keys; existing bound case passed | GREEN 09:24; refactor 09:25 with `LoginHistoryServiceReadTest` and `AccessHistoryReadIT` |
| Unicode input | 09:26, 2 failures out of 6: Unicode edge whitespace survived normalization | GREEN/refactor 09:27, with all four enhanced collection suites |

Focused commands used Maven `verify` with `-Dtest=...` for affected unit suites and
`-Dit.test=...` for the named MySQL integration suites. Representative final runs:

```bash
./mvnw -q -Dtest=WhitelistPaginationTest -Dit.test=WhitelistSearchIT,WhitelistPaginationIT -Dlogging.level.root=ERROR verify
./mvnw -q -Dtest=UserDirectoryServiceTest -Dit.test=UserDirectoryQueryIT -Dlogging.level.root=ERROR verify
./mvnw -q -Dtest=WhitelistPaginationTest,WhitelistAdminRoleTest,WhitelistRequestExpirationTest -Dit.test=RequestCollectionIT,WhitelistPaginationIT -Dlogging.level.root=ERROR verify
./mvnw -q -Dtest=LoginHistoryServiceReadTest -Dit.test=AccessHistoryQueryIT,AccessHistoryReadIT -Dlogging.level.root=ERROR verify
./mvnw clean verify
```

The added suites finish with **101 tests, zero failures/errors/skips**:

| Added suite | Tests | Key evidence |
|---|---:|---|
| `WhitelistSearchIT` | 10 | Older matching email beyond first 100; literal wildcards, date bounds, visibility and filtered counts |
| `UserDirectoryQueryIT` | 40 | Compound names and collation; statuses; exact legajo; 105 tied rows; all collection sizes 1/6/8/10/20/50/100; overflow; legacy array; persisted-actor checks |
| `RequestCollectionIT` | 28 | 108-row page/summary agreement; overdue PENDING versus stored EXPIRED; repeated states; all date pairs; canonical UUID; every sort key; nullable resolution |
| `AccessHistoryQueryIT` | 14 | 105-row paging; owner isolation; soft deletion; null locations; ISO country; literal city; dates; forbidden IP/userId/sort |
| `CollectionQueryContractTest` | 8 | Unicode normalization; UTC equality/range rejection; startup size bounds; enum token and raw-length limits |
| `CollectionQueryPlanIT` | 1 | 1,000 whitelist fixtures, filtered count 11 and five MySQL EXPLAIN statements |

### 10.2 Full build and reports

`./mvnw clean verify` completed with **BUILD SUCCESS** at **09:59:45Z**:

- Surefire: 733 tests, 0 failures, 0 errors, 4 skipped.
- Failsafe: 806 tests, 0 failures, 0 errors, 1 skipped.
- Checkstyle: 0 violations. PMD check passed.
- MySQL 8.4 Testcontainers and Redis integration suites ran. Flyway validated
  the 73 existing migrations and applied the schema through version 104.
- The five preexisting skips are `MmdbGeoLocatorTest` (four cases) and
  `LoginHistoryGeoIT` (one): they require the optional local GeoIP MMDB database.
  No tests were disabled by this feature.
- `git diff --check` passed. No new Flyway migrations were needed.

Earlier full-build attempts exposed a transient Garage/S3 connection failure
(its isolated suite and the final full run passed), and a request-sort fixture
whose creation timestamps were overwritten by auditing. The latter was corrected
by explicitly pinning equal timestamps before asserting the ID tie breaker.
A preliminary full run with ERROR-level logging also suppressed a WARN message
asserted by an existing Bitbucket test; the final build uses the exact command
above with normal logging. These failed attempts are not counted as successful
verification.

Reports are generated under `target/surefire-reports/`, `target/failsafe-reports/`,
`target/checkstyle-result.xml`, and `target/pmd.xml`.
The build output was retained by the execution harness as
`tool_139d4c514001v3Xb0STXo2aTQA`.

After completing the OpenAPI descriptions, a final focused `verify` at 10:03Z
passed `CollectionQueryContractTest` (8), `OpenApiIT` (14), and
`WhitelistSearchIT` (10), plus Checkstyle and PMD:

```bash
./mvnw -q -Dtest=CollectionQueryContractTest -Dit.test=OpenApiIT,WhitelistSearchIT verify
```

This focused run refreshes the aggregate Failsafe summary to 24 tests; the full
733/806 build totals above are preserved in the cited full-build log.

### 10.3 Coverage

The tracked `pom.xml` has no JaCoCo execution or coverage gate. The earlier
implementation notes claimed coverage percentages, but those are not reproducible
with the committed build configuration and are not used as acceptance evidence.
Current verification reports test outcomes and the configured Checkstyle/PMD gates.

### 10.4 Query plans and remaining performance work

`CollectionQueryPlanIT` executes diagnostic SQL equivalent to the principal
predicates against MySQL, not H2. Its whitelist fixture has 1,000 rows:

| Predicate | Observed access / extra |
|---|---|
| Whitelist substring, visible roles, newest page | `ALL`; `Using where; Using filesort` |
| Matching whitelist count | `ALL`; `Using where` |
| Directory email OR concatenated full-name substring | `ALL`; `Using where; Using filesort` |
| Requests PENDING and creation lower bound | `ref`, existing `idx_whitelist_requests_due`; `Using where` |
| Own history with country/date and newest order | `range`, existing `idx_login_history_user_time`; backward index scan |

Optimizer row estimates reflect test statistics and uncommitted fixtures, not
production cardinality. Only the whitelist is populated with 1,000 diagnostic
rows; the other plans are structural checks, not large-dataset benchmarks.
No production latency or cardinality claim follows from this test. Contains/OR
searches remain scanning predicates. Gather realistic production-like statistics
and workload timings before choosing any index or search-strategy migration.
Existing invitation metadata lookup remains at most one lookup per returned
whitelist row; batching that lookup is separate dependent work.

### 10.5 Deferred dependent features

- **Session pagination:** `RedisTokenStore.findSessions` prunes expired index
  members, reads the complete expiration-scored set, multi-gets records, includes
  legacy session data, then sorts by `lastUsedAt` descending with null last.
  Correct efficient paging in that order needs a maintained last-use index or an
  agreed storage change. Limiting the expiry index would return incorrect pages.
  No cap was added and no revocation command was truncated. Existing
  `SessionManagementIT` (3), `SessionStoreIT` (6), `SingleSessionRefreshIT` (6) and
  `SessionCookieIT` (5) all pass in the full build. Production cardinalities were
  not measured.
- **Invitation state/expiry filters:** deferred until live-versus-historical
  invitation semantics and a count-safe join/batch design are agreed. Existing
  invitation metadata and duplicate protection remain operational.
- **Frontend migration:** pending as a separate task, following section 9;
  no frontend files were edited.

### 10.6 Implementation files

Production paths below are relative to
`src/main/java/ar/edu/utn/frc/tup/p4/usersservice/`:

- `config/PaginationProperties.java`.
- `users/queries/{QueryParameters,QueryPaging,CollectionPredicates,WhitelistQuery,DirectoryQuery,RequestQuery,HistoryQuery}.java`.
- `users/controllers/{UserCollectionController,RequestCollectionController}.java`,
  plus enhanced `WhitelistController.java` and `AccessHistoryController.java`.
- `users/services/{UserCollectionService,RequestCollectionService,ReviewerAuthorization}.java`, plus
  enhanced `WhitelistService.java` and `LoginHistoryService.java`.
- `users/dto/{CollectionPageResponse,RequestSummaryResponse}.java`, plus additive
  `WhitelistRequestResponse.java` and the stored-timestamp getter in
  `users/entities/WhitelistRequest.java`.
- `users/repositories/{EmailWhitelistRepository,UserRepository,WhitelistRequestRepository,LoginHistoryRepository}.java`.

The six original query test files and two compatibility test files are under
`src/test/java/ar/edu/utn/frc/tup/p4/usersservice/users/` and are named in section
10.1 and the final compatibility audit. Existing M2M directory controllers/services
and session storage are unchanged.

### 10.7 Manual acceptance checklist for the subsequent integration task

This checklist is supplied for follow-up; no manual application/browser testing
was performed during this backend delivery.

- [ ] Through the gateway, search a whitelist with more than 100 entries for an
  older email; confirm the first server-filtered page and matching totals.
- [ ] Migrate users/request views to additive pages and read snake_case totals
  through the existing response case conversion.
- [ ] Confirm request tabs and profile badge use summary filters consistently;
  an overdue but persisted PENDING request must remain in the pending count.
- [ ] Reset page after search/filter changes; verify final pages, empty results,
  invalid input Problem Details, and stale-page recovery after a mutation.
- [ ] Compare allowed actor populations with legacy views; verify existing
  registration, course eligibility and selector behavior through their own APIs.
- [ ] Check UTC date picker conversion, city/country filtering, history retention
  text and absence of IP in the own-history view.
- [ ] Keep selected identities across selector pages; confirm debounce/cancellation
  and no page-local sorting or counts.
- [ ] Confirm the full session list and revoke-one/revoke-others behavior remain
  intact; session pagination is not part of this delivery.

The complete source scope is **PARTIALLY COMPLETE** because the explicitly
dependent invitation filters and conditional session pagination are deferred.
Publication and synchronization evidence belongs to the final compatibility audit.

### 10.8 Final compatibility audit

On **2026-10-16**, before integration, the focused Maven `verify` passed 55 unit
tests and 136 integration tests, with zero failures, errors or skips. This includes
19 legacy HTTP contract cases and 10 complete-collection reconstruction cases.
Checkstyle reported zero violations and PMD passed; MySQL validated 73 migrations.
Frontend service contracts were inspected read-only. No baseline test rerun or
manual application/browser tests are claimed by this finalization.

Normal merge `d07c35187ecc40943db8028522eed24e1c3ca62c` integrated develop
without conflicts. The same focused command passed again after the merge at
10:53:10Z: **55 unit and 136 integration tests**, no failures/errors/skips.

The exact **`./mvnw clean verify`** then completed with **BUILD SUCCESS** at
**11:00:55Z** (07:35 min): **806 unit cases** (802 passed, 4 skipped) and
**924 integration cases** (923 passed, 1 skipped), **0 failures and 0 errors**.
The five existing GeoIP cases require the optional local MMDB database.
Checkstyle: **0 violations**; PMD: **passed**. Flyway validated/applied **74
migrations through V105**, retaining develop's TOTP schema changes. Only docs
changed after these executions. Generated reports are not committed.

These totals describe the October 16 integration; section 10.9 supersedes them.
Detailed execution evidence, skip reasons, compatibility qualifications and CI
trigger limitations are maintained in
[the compatibility audit](AUDIT-users-pagination-backward-compatibility.md).

### 10.9 Second review and latest develop integration

On **2026-10-17**, the second review was addressed from feature HEAD
`9204e065a6a9aae6e21af078342dafb0ea085d98`:

- `QueryPaging` validates size before negative-page and long-offset checks. Each
  caller supplies an allowlisted default sort explicitly; direction and ID ties
  retain their existing behavior.
- Directory full-name searches use `COALESCE` for each component. Both columns
  are `NOT NULL` in the actual MySQL schema, confirmed by an integration test;
  nullable fixtures would violate that contract and were not introduced.
- Legacy size **10/100** is centralized and remains independent of configurable
  additive-route sizes. A MySQL HTTP suite with configured default **8** and
  maximum **12** verifies both contracts, including filtered legacy requests.
- A shared injected `ReviewerAuthorization` loads the active persisted actor
  once, permits only ADMIN/GESTOR and returns the actor for reuse. Controller
  guards, service checks, visibility and role-specific operations are retained.
- Optional category selection accepts one entirely blank value as absent and
  deduplicates valid values in first-seen order. Malformed empty tokens, unknown
  enums, mixed blank occurrences and combined raw input over 255 characters are
  rejected. Presence-based strict parsing for enhanced legacy routes is unchanged.
- Useful endpoint summaries and override authorization warnings were restored.

The size-precedence and category corrections were first demonstrated by failing
tests and then made green. Focused `verify` passed at **20:22:22Z**, including
**177 integration cases**, with no failures, errors or skips. The SQL null case
cannot be reproduced on the supported `NOT NULL` schema; the defensive Criteria
change is covered by real-database non-null, partial/full-name and email searches.

A normal non-fast-forward merge integrated develop
`a414150e6fa9d553e1332bc1690eb9210ff96075`. Two conflicts were resolved individually
in `WhitelistService` and its role test: develop's dynamic institutional-domain
policy and removal of obsolete constructors were retained alongside reviewer
authorization and pagination. The pagination fixture was adapted to the combined
constructor. Incoming emergency recovery, device scopes, configuration, error
contracts and migration **V106** remain included.

The exact **`./mvnw clean verify`** passed on the integrated tree at
**2026-10-17T20:29:24Z**, elapsed **05:50 min**:

| Phase | Reported cases | Passed | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|---:|
| Surefire / unit | 993 | 989 | 0 | 0 | 4 |
| Failsafe / integration | 1,036 | 1,035 | 0 | 0 | 1 |
| Total | 2,029 | 2,024 | 0 | 0 | 5 |

Totals agree with the final XML reports and Failsafe summary, without adding
earlier focused runs. The five existing optional-MMDB skips are
`MmdbGeoLocatorTest` (4) and `LoginHistoryGeoIT` (1). Checkstyle reported **0
violations**, PMD **7.7.0** passed and `ArchitectureTest` passed all **8** checks.
Testcontainers exercised MySQL **8.4**, Redis **7-alpine**, Kafka **3.8.0** and
Garage **2.3.0**. Flyway applied **75 migrations through V106**; no pagination
migration or speculative index was added. Only documentation changed after this
full verification. No manual application or browser tests were performed.
