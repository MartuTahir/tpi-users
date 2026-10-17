# Users pagination backward-compatibility audit

## Scope and evidence

This audit finalizes the additive collection feature on
`feature/users-pagination-filtering-sorting`. The original feature commit is
`0b8d899a76702a7a8091e85ee4a5dd028ddd695a`; the integration baseline fetched on
2026-10-16 is `origin/develop` at `0bafc7d35e79d6718f8835d6f50495c58a13b642`.
`origin/main` at `792ed3a22fbcd1a5914cf1e6b472cc92bf301d9f` is an ancestor of
that develop baseline (87 commits behind). No main-only integration is needed.

The [technical specification](SPEC-users-pagination-filtering-sorting.md) defines
the parameters, sort allowlists, response formats and deferred work. This audit
records actual source inspection and automated regression evidence. Earlier
uncommitted notes referred to a missing audit and historical test/coverage totals;
those claims are not used to establish the updated branch's verification.

## Legacy contract comparison

| Existing route | Preserved contract | Regression evidence |
|---|---|---|
| `GET /api/users` | Complete array, existing projection and role-dependent nondeleted population, newest first; paging/filter keys remain ignored | 105+ account fixtures for ADMIN/GESTOR/PROFESSOR; exact fields and population; all opt-in pages reconstruct the array |
| `GET /api/users/whitelist` | Existing flat page, page 0 / size 10, size 1–100, invitation metadata and GESTOR visibility; legacy extras tolerated without new keys | Default, blank, repeated and explicit paging; repeated unknown extras; exact legacy JSON equality; filtered search beyond first 100 rows |
| `GET /api/users/whitelist/requests` | Complete array, existing stored statuses and strings; reads do not expire requests | 108 request fixtures including overdue PENDING and APPROVED/REJECTED/EXPIRED; reconstruction at sizes 20 and 100 |
| `GET /api/users/me/access-history` | Existing flat page, page 0 / size 10, retention metadata, owner isolation and no IP; legacy extras tolerated without new keys | 25+ fixtures, explicit/default/blank/repeated paging and unknown extras, exact legacy JSON equality, null locations and validation Problem Details |
| `GET /api/users/auth/sessions` | Complete array, last-use ordering, current-session marker, no read-side revocation | 25 Redis sessions remain present even when page/size keys are supplied; fixture sessions cleaned up |

`resolved_at` is an additive nullable request-row property: approval/rejection set
it, while pending/expired rows keep null. Existing request arrays are neither
wrapped nor truncated. Strict external clients rejecting additional JSON fields
were not inspected and may need an explicit schema update.

### Observable validation extensions

The second review centralizes the historical whitelist/history default 10 and
maximum 100 without applying new-route `users.pagination.*` overrides to them.
Both filtered and unfiltered paths retain those limits. New directory/request
routes still use configured bounds. For their optional status filters, one blank
value is absent, valid duplicates are deduplicated, malformed empty list tokens
are rejected, and combined raw input is bounded at 255 characters. This does not
change the key-presence rule below; the technical specification defines details.

Whitelist and own history retain the original service path whenever no new key
is present. Unknown extras, including repeated ones, remain ignored, and Spring's
original `page`/`size` binding is preserved, including blank/repeated values.
Strict parsing is selected by the presence of `email`, `createdFrom`, `createdTo`,
`sort` or `direction` on whitelist, or `loggedFrom`, `loggedTo`, `country` or `city`
on own history, even for blank values. Only that flow rejects unknown keys and
repeated scalars with HTTP 400 `application/problem+json`, type `validation`.
New keys retain their defined filters and all existing validation and paging limits.
Legacy directory/request/session array handlers still ignore these parameters.

## New and extended query contracts

- `/api/users/paged`: existing directory rows in a flat database page; `q`, exact
  `legajo`, statuses and creation bounds; fixed created/name/email/status ordering.
- `/api/users/whitelist/requests/paged`: email, persisted statuses, requester UUID,
  creation/expiration/resolution ranges; fixed created/email/status/expiry/resolution
  ordering. Nullable resolution ordering follows MySQL.
- `/api/users/whitelist/requests/summary`: the same filtered population counted by
  persisted state in one grouped query using the same `RequestQuery` predicate,
  including status filters and zero for absent states; no pagination or sorting parameters.
- Whitelist adds literal email contains, creation bounds and reviewed sorting.
- Own history adds login bounds, ISO country and literal city contains, retaining
  fixed newest-first order and the original privacy boundary.

New pages default to page 0 / size 20; configuration constrains default/max sizes
to `1 <= default <= max <= 100`. Existing pages retain size 10. Stable unique-ID
tie breakers prevent ambiguous equal-key ordering. Counts and content use the same
typed JPA predicates, before database offset/limit. Empty page 0 has zero totals;
later out-of-range pages, negative/overflow offsets, invalid dates/enums, unlisted
sort keys and unsupported keys produce validation errors. Literal `%`, `_`, escape
characters and Unicode whitespace are covered by query regressions.

## Architecture and access-control preservation

`UserCollectionController` and `RequestCollectionController` expose the additive
routes. Their services enforce existing persisted-actor boundaries and use
`JpaSpecificationExecutor` repositories. `users/queries` contains bounded parsing,
typed predicates, public-to-entity sort mappings and page-range validation.
`CollectionPageResponse` and `RequestSummaryResponse` retain snake_case JSON.
Existing whitelist/history controllers retain their original no-filter service
paths. No role/permission, authentication or authorization policy is redesigned.

The fetched develop delta introduces TOTP second-factor functionality. Source
comparison of that delta found no changes to the feature's users controllers,
services, DTOs or repositories. Normal merge commit
`d07c35187ecc40943db8028522eed24e1c3ca62c` retained that implementation without
conflicts. The complete post-merge regression suite passed, including the new
TOTP suites. The PR diff against develop contains no changes to authentication,
shared security, migrations, build configuration, workflows or instruction files.

## Read-only frontend consumer inspection

Paths below are relative to the frontend reference `src/app/`; no frontend files
were modified or frontend tests executed.

| Consumer | Observed request/expectation |
|---|---|
| `features/admin/data-access/admin-users.service.ts` | `listUsers()` expects an array; whitelist sends only page/size; request queue expects an array |
| `features/admin/pages/users-list-page/users-list-page.component.ts` | Filters/sorts locally and slices the full directory; migration must replace those operations together |
| `features/admin/pages/whitelist-admin-page/whitelist-admin-page.component.ts` | Search uses an initial 100-entry pool; requests and pending/resolved counts are filtered locally |
| `features/profile/data-access/access-history.service.ts` | Sends only page/size and consumes the existing own-history page |
| `features/profile/data-access/active-sessions.service.ts` | Reads the complete session array and retains global close-other-sessions behavior |

These inspected consumers do not send unknown/repeated scalar keys. This is scoped
source evidence, not an exhaustive guarantee for every external consumer. Future
frontend migration must reset page on filter changes, preserve selections across
pages, use server counts/summary, handle stale out-of-range pages, and preserve
case conversion and existing access boundaries.

## Automated verification

### Pre-integration focused execution

Executed on 2026-10-16, finishing at 10:46:35Z:

```bash
./mvnw -Dtest=CollectionQueryContractTest,WhitelistPaginationTest,UserDirectoryServiceTest,LoginHistoryServiceReadTest -Dit.test=LegacyHttpCompatibilityIT,PaginatedCollectionCompatibilityIT,WhitelistSearchIT,UserDirectoryQueryIT,RequestCollectionIT,AccessHistoryQueryIT,CollectionQueryPlanIT,OpenApiIT verify
```

- Unit tests: 55 passed, 0 failures/errors/skips.
- Integration tests: 136 passed, 0 failures/errors/skips.
- Includes `LegacyHttpCompatibilityIT` (19) and
  `PaginatedCollectionCompatibilityIT` (10), all passing.
- MySQL 8.4 and Redis Testcontainers executed; Flyway validated 73 migrations.
- Checkstyle: 0 violations. PMD: passed. Build: **SUCCESS**.

### Original post-integration verification (2026-10-16)

Both executions below ran on integration commit
`d07c35187ecc40943db8028522eed24e1c3ca62c` on 2026-10-16. Only documentation
was subsequently updated; no production or test code changed after verification.

1. Repeated the exact focused command above after the merge: **BUILD SUCCESS**,
   finished at **10:53:10Z**, elapsed **52.622 s**. Unit tests: **55**;
   integration tests: **136**; **0 failures, 0 errors, 0 skips** in both phases.
   Checkstyle: **0 violations**; PMD: **passed**; Flyway: **74 migrations**.
2. Executed the required complete clean build with normal logging and no skip or
   test-selection flags:

   ```bash
   ./mvnw clean verify
   ```

   **BUILD SUCCESS**, finished at **11:00:55Z**, elapsed **07:35 min**:

   | Phase | Reported cases | Passed | Failures | Errors | Skipped |
   |---|---:|---:|---:|---:|---:|
   | Surefire / unit | 806 | 802 | 0 | 0 | 4 |
   | Failsafe / integration | 924 | 923 | 0 | 0 | 1 |
   | Total | 1,730 | 1,725 | 0 | 0 | 5 |

   The existing skips are `MmdbGeoLocatorTest` (4) and `LoginHistoryGeoIT` (1):
   their enablement condition requires `geo-data/dbip-city-lite.mmdb`, the optional
   local GeoIP database. No test was disabled or bypassed for this delivery.
   Checkstyle: **0 violations**; PMD 7.7.0 check: **passed**. MySQL 8.4
   Testcontainers validated and applied **74 migrations through V105**, including
   develop's TOTP migration; this feature adds no migration.

Generated evidence remains under ignored `target/surefire-reports/`,
`target/failsafe-reports/`, `target/checkstyle-result.xml` and `target/pmd.xml`;
reports are not committed. The tracked build has no JaCoCo execution, so no
coverage percentage is claimed. Historical implementation totals in the SPEC are
not substituted for these new post-integration results.

### Publication checks

A subsequent explicit fetch of main, develop and the feature branch confirmed
the same main/develop baseline SHAs. Develop is an ancestor of the integrated
feature branch. The branch is published by a normal push, without rewriting
existing commits. The review target is **develop**, never main.

Workflow inspection found that `Check Pull Request` validates branch naming for
PRs opened against develop. `Code checks CI` runs Maven only for PRs targeting
main or `release/**`; `Docker Image CI` runs on pushes to main. Neither Maven nor
image CI is expected for this develop PR under the current configuration. Actual
GitHub check status must be read from the PR; the local success above is not a
claim that GitHub executed Maven.

## Second review and latest develop integration (2026-10-17)

Starting from feature HEAD `9204e065a6a9aae6e21af078342dafb0ea085d98`, the second
review corrected size-validation precedence, made default sort keys explicit,
added defensive Criteria `COALESCE` for full names, centralized the intentionally
separate legacy size policy, extracted database-backed reviewer authorization,
clarified optional category parsing and restored useful authorization Javadocs.
The actual MySQL name columns remain `NOT NULL`; schema guarantees were not
weakened to construct unsupported nullable fixtures.

Develop `a414150e6fa9d553e1332bc1690eb9210ff96075` was integrated by a normal
non-fast-forward merge. The two conflicts in `WhitelistService` and its role test
were resolved individually. Develop's dynamic institutional-domain provider and
removal of obsolete constructors were preserved, together with the pagination
actor-reuse policy. The pagination fixture was adapted to the combined service
constructor. New develop security contracts, scopes, configuration and **V106**
were retained.

The complete, unfiltered **`./mvnw clean verify`** finished with **BUILD SUCCESS**
at **2026-10-17T20:29:24Z**, elapsed **05:50 min**:

| Phase | Reported cases | Passed | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|---:|
| Surefire / unit | 993 | 989 | 0 | 0 | 4 |
| Failsafe / integration | 1,036 | 1,035 | 0 | 0 | 1 |
| Total | 2,029 | 2,024 | 0 | 0 | 5 |

Final XML totals and the Failsafe summary agree with the log. Focused runs are
not added to these totals. The five skips remain the optional-MMDB cases already
identified above. Checkstyle had **0 violations**; PMD **7.7.0** passed; all **8**
architecture checks passed. MySQL 8.4 Testcontainers applied **75 migrations
through V106**, and Redis, Kafka and Garage integration suites ran. Only
documentation changed after this full build. Generated reports remain ignored.

Affected coverage includes `QueryPagingTest` (19), `CollectionQueryContractTest`
(20), `ReviewerAuthorizationTest` (5), `PaginationConfigurationIT` (5),
`UserDirectoryQueryIT` (46), `RequestCollectionIT` (32),
`LegacyHttpCompatibilityIT` (26), `PaginatedCollectionCompatibilityIT` (10),
`WhitelistSearchIT` (20), `AccessHistoryQueryIT` (22), `CollectionQueryPlanIT` (2)
and `OpenApiIT` (14), all without failures, errors or skips. Custom configuration
tests confirm additive defaults/maxima **8/12** while filtered and unfiltered
legacy routes retain **10/100**. Presence of a new key, even blank, still enables
strict validation. This record supersedes the October 16 verification totals;
historical merge evidence above remains historical, not the latest baseline.

## Known limitations and review focus

- Session pagination is deferred: Redis's expiration-scored index cannot correctly
  page the existing last-use ordering without a storage/index contract change.
- Invitation-derived state/expiry filters are deferred pending live-versus-history
  semantics and a count-safe join/batch design. Existing page-bounded metadata
  lookups retain their N+1 cost.
- Contains and concatenated-name searches can scan eligible rows. EXPLAIN tests
  provide diagnostics, not production latency guarantees; no speculative migration
  or index was added. Stable offset pages are not immutable concurrent snapshots.
- The five optional GeoIP database-dependent cases were skipped as recorded above;
  real-database GeoIP lookup remains unverified in this environment.
- Manual application/browser and gateway end-to-end tests are follow-up work;
  none are claimed here.
- `Code checks CI` currently targets only `main` and `release/**`, not `develop`.
  A successful local build must not be presented as a successful GitHub Maven job.

Review API compatibility, persisted-actor visibility, predicate/count equivalence,
sort allowlists and ties, page metadata, SQL cost, regression assertions and the
consistency between this audit, the SPEC and OpenAPI descriptions.
