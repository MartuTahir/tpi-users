# Users pagination backward-compatibility audit

## Scope and evidence policy

The [technical specification](SPEC-users-pagination-filtering-sorting.md) defines
the current endpoint contracts. This audit maps compatibility/security guarantees
to automated regressions and identifies residual risks. Historical integration
SHAs, review iterations and execution totals remain traceable in Git and PR #166;
they are not current API facts or substitutes for verifying a new commit.

## Legacy contracts

| Existing route | Preserved behavior | Regression evidence |
|---|---|---|
| `GET /api/users` | Complete existing array, role-dependent nondeleted population, projection and newest-first order; query keys ignored | 105+ accounts, ADMIN/GESTOR/PROFESSOR visibility, exact fields, full reconstruction from opt-in pages |
| `GET /api/users/whitelist` | Flat page, default 0/10, size 1–100, invitation metadata and GESTOR visibility | Default/blank/repeated/explicit paging, repeated unknown extras, exact legacy JSON, older email beyond first 100 |
| `GET /api/users/whitelist/requests` | Complete array and persisted states; reads do not expire requests | 108 mixed-state requests, overdue PENDING, reconstruction at sizes 20/100 |
| `GET /api/users/me/access-history` | Flat page, default 0/10, retention, owner isolation, no IP | 25+ rows, original paging/binding/extras, exact JSON, null locations and validation errors |
| `GET /api/users/auth/sessions` | Complete array, last-use order, current marker, no read-side revocation | 25 Redis sessions remain present with page/size keys; fixture cleanup |

Primary suites: `LegacyHttpCompatibilityIT`, `PaginatedCollectionCompatibilityIT`,
`WhitelistPaginationTest`, `WhitelistSearchIT`, `AccessHistoryQueryIT` and the
existing session suites. These regressions pin the supported contracts; they are
not an exhaustive inventory of external clients.

`resolved_at` is additive and nullable: approval/rejection set it; pending/expired
keep null. Arrays are not wrapped/truncated. External clients rejecting additional
JSON properties may need a schema update; their behavior is not established here.

## Intentional validation extensions

- Legacy directory/request/session arrays keep ignoring query keys.
- Whitelist/history without a new key retain original service paths, tolerated
  unknown/repeated extras and Spring binding of absent/blank/repeated paging.
- Presence of a new whitelist key (`email`, `createdFrom/To`, `sort`, `direction`)
  or history key (`loggedFrom/To`, `country`, `city`), **even blank**, enables strict
  parsing. Unknown keys/repeated scalars return HTTP 400 Problem Details.
- New page/summary routes are always strict. Empty category selection does not
  turn strict parsing off. Frontend clients must remove unsupported keys.
- Category tokens are trimmed, empties ignored and valid values deduplicated in
  first-seen order; unknown/case-mismatched enums still fail. The combined raw
  255-character budget and early occurrence bound prevent unbounded normalization.
- New page routes use configured default/max sizes (20/100 normally); filtered
  and unfiltered legacy pages retain 10/100. Configuration tests use 8/12 to prove
  the distinction. Scalar validation and explicit sort allowlists are unchanged.

`CollectionQueryContractTest`, `QueryPagingTest`, `PaginationConfigurationIT`,
`UserDirectoryQueryIT`, `RequestCollectionIT` and legacy suites cover these rules,
including all-empty filters combined with unsupported parameters.

## Authorization, visibility and query consistency

Controller guards and service checks both remain enforced. Directory visibility
uses the active persisted actor: ADMIN sees nondeleted accounts, GESTOR/PROFESSOR
the existing staff subset, other roles are denied. No ACTIVE-only or client-role
filter is introduced. Whitelist/request services share `ReviewerAuthorization`,
load one active persisted ADMIN/GESTOR actor and reuse it. Forged header roles,
missing/deleted actors and disallowed persisted roles cannot expand access.
Operation-specific invitation restrictions, account gates, session/security rules
and own-history owner isolation remain independent.

Typed predicates apply visibility/filters before limit/offset and identically to
counts. Stable ordering ends in ID, including equal timestamps. UTC bounds are
inclusive-from/exclusive-to; nullable resolution/location semantics are preserved.
Request summaries perform one grouped aggregation over the same filters and
stored states, including overdue PENDING, filling absent categories with zero.
Request rows have no soft-delete column; existing soft-deletion predicates remain
on the entities that support them. JSON fields/envelopes remain unchanged except
the documented additive request timestamp.

Evidence includes `ReviewerAuthorizationTest`, `WhitelistAdminRoleTest`, directory,
request/history integrations and statement-count assertions: one actor lookup,
one grouped summary, no duplicate authorization query. `OpenApiIT` and architecture
tests protect documentation exposure and module boundaries.

## Database and performance qualifications

- The supported schema is MySQL 8.4 LTS, `utf8mb4_0900_ai_ci`, as required by the
  service SPEC and relevant Flyway DDL. `CollectionQueryPlanIT` verifies actual
  MySQL server/database/table/searched-column collations, not H2. Behavior tests
  verify case/accent-insensitive matching and literal `%`, `_`, `!` and backslash.
  Name Criteria and diagnostic SQL both include `COALESCE`; name columns remain
  NOT NULL. No blanket `LOWER()`, speculative index or schema migration is needed.
- An externally configured production database was not inspected. A deployed
  case-sensitive schema would violate this documented contract and needs a schema
  assessment rather than silently assuming test collation proves live deployment.
- Leading-wildcard/OR/full-name searches can scan and filesort. Existing indexes
  may help request/status and history/owner/date predicates. EXPLAIN is diagnostic,
  with a 1,000-row whitelist fixture, not a production-scale latency guarantee.
- New directory/request pages preflight a filtered COUNT at offsets >=1,000,000.
  Impossible pages return the established 400 without a content query; valid deep
  pages remain accepted. Normal pages add no preflight COUNT. Unit boundary tests
  and MySQL statement counts cover the strategy. Expensive COUNT, valid deep pages
  and unchanged legacy deep offsets remain residual costs; no arbitrary cap or
  legacy-limit change is introduced.
- Offset ordering is not a cross-request snapshot. Invitation metadata retains
  page-bounded N+1 lookups; derived invitation filters await agreed semantics and
  a count-safe query design. Session pagination awaits a last-use index/storage
  contract; expiry-index truncation would be incorrect.

## Verification and pending integration

Run `./mvnw clean verify` after all source/documentation changes. Compare final
Surefire/Failsafe XML and console totals, skip reasons, Flyway, Checkstyle, PMD
and architecture results; do not sum earlier focused runs. Generated reports are
ignored under `target/`; the build does not provide a coverage-percentage gate.
Optional `MmdbGeoLocatorTest`/`LoginHistoryGeoIT` require a local GeoIP MMDB file.

Local Maven success and GitHub Actions status are separate evidence. The naming
workflow validates branches, not PR titles, and runs on PR opening; a later push
does not guarantee a new run. Billing/execution failures and required approvals
must be checked in GitHub before claiming merge readiness. Do not bypass rules.

Frontend integration must opt into server pages/counts, preserve response casing,
send only supported query keys, reset stale pages, debounce/cancel searches and
retain selected identities. Legacy consumers must migrate before array removal.
Gateway/manual application acceptance, frontend integration and live production
cardinality/latency remain follow-up validation; no manual execution is claimed.
