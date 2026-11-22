# Users pagination, filtering and sorting

## 1. Scope

This specification defines the current database-side collection contracts.
The [compatibility audit](AUDIT-users-pagination-backward-compatibility.md)
maps preserved behavior to regression suites and records remaining risks.
Execution totals, review discussions and integration history belong in the PR
and Git history rather than this maintained API reference.

Legacy arrays remain complete. Mutations, individual resources, registration,
identity enrichment, M2M directory APIs, roles, scopes, authentication, account
gates and course eligibility retain their existing contracts. New routes preserve
controller authorization and persisted-actor checks; no client-selected role
filter expands the accessible population. Frontend migration is separate work.

## 2. Routes and wire format

| Route | Response | Default size |
|---|---|---:|
| `GET /api/users` | Complete existing directory array | N/A |
| `GET /api/users/whitelist` | Existing flat whitelist page with invitation metadata | 10 |
| `GET /api/users/whitelist/requests` | Complete existing request array, with additive nullable `resolved_at` | N/A |
| `GET /api/users/paged` | Flat page of existing directory rows | 20 |
| `GET /api/users/whitelist/requests/paged` | Flat page of request rows | 20 |
| `GET /api/users/whitelist/requests/summary` | Counts by persisted state and total | N/A |
| `GET /api/users/me/access-history` | Existing own-history page with retention metadata, never IP | 10 |
| `GET /api/users/auth/sessions` | Complete existing own-session array | N/A |

JSON properties remain snake_case; query names are case-sensitive camelCase.
Pages have no `data/pagination/success` envelope:

```json
{"content":[],"page":0,"size":20,"total_elements":0,"total_pages":0}
```

## 3. Shared validation and paging

- `page` is zero-based, default 0. Negative values and offsets above
  `Integer.MAX_VALUE` are invalid. Offset multiplication uses `long`.
- `size` must be positive. Whitelist/history retain default 10 and maximum 100,
  including filtered requests. Only the two new page routes use
  `users.pagination.default-size` (20) and `users.pagination.max-size` (100),
  constrained to `1 <= default <= max <= 100`. For example, configuration 8/12
  does not change legacy limits. Strict parsing validates size before page
  sign/offset checks.
- Each query declares its allowlisted default sort explicitly. The default is
  `createdAt DESC`, except history's fixed `loggedInAt DESC`. Custom `direction`
  accepts `asc`/`desc` case-insensitively. Unique ID is the final tie breaker in
  the same direction; arbitrary entity paths are not accepted.
- Empty filtered page 0 succeeds with zero totals. Any later out-of-range page
  returns HTTP 400. Counts and content apply the same visibility and filters.
- Strict scalar parameters occur once. Unknown keys, repeated scalars, invalid
  enums/sorts, malformed UUIDs/dates and invalid bounds produce HTTP 400
  `application/problem+json`, type `validation`, without disclosing sensitive
  values. Scalar parsing is not relaxed by category normalization.
- `status` accepts repeated occurrences and comma-separated tokens. Surrounding
  Unicode whitespace is stripped; empty tokens are ignored; valid values are
  deduplicated in first-seen order. Missing/null values or no nonempty tokens
  mean no category selection. Nonempty values must match the endpoint's declared
  enum exactly. OR applies within a category, AND between different filters.
- The category raw-input budget remains **255 characters**, including separators
  between occurrences, before trimming/deduplication. At most 256 occurrences
  can fit that budget; excessive separators/blanks are rejected before processing.
  `PENDING,`, ` ,PENDING` and `PENDING,,APPROVED` are valid request statuses;
  `PENDING,INVALID` is not. `PENDING` is not a directory account status.
- Text is trimmed and consecutive Unicode whitespace collapsed; blank means no
  filter. Maximum lengths: `q` 200, `email` 255, `legajo` 20, `city` 100.
  Contains searches treat `%`, `_`, `!` and backslash literally: patterns escape
  `%`, `_` and `!`, with explicit SQL `ESCAPE '!'`.
- Dates require ISO-8601 UTC (`Z` or zero offset), not local dates/nonzero offsets.
  Ranges are `[from,to)` and require `from < to` when both are supplied.
- Stable offset ordering is not an immutable snapshot across concurrent writes.

### Legacy versus strict processing

Legacy directory, request and session array handlers still ignore query keys:
they neither truncate nor wrap their complete collections.

Whitelist and own history preserve their original service paths when **no new
key is present**. Unknown/repeated extras remain tolerated, and original Spring
binding of absent, blank or repeated `page`/`size` is preserved with default 0/10.

Presence of any new key, **even empty**, selects strict parsing:

| Endpoint | Keys selecting strict processing |
|---|---|
| Whitelist | `email`, `createdFrom`, `createdTo`, `sort`, `direction` |
| Own history | `loggedFrom`, `loggedTo`, `country`, `city` |

Thus `/whitelist?unexpected=value` retains legacy behavior, while
`/whitelist?email=&unexpected=value` returns 400. New page/summary routes are
always strict. Empty/all-empty categories never disable their parameter allowlist.

## 4. Endpoint-specific contracts

### Whitelist

- Filters: `email` (literal contains), `createdFrom`, `createdTo`.
- Sorts: `createdAt`, `email`; default `createdAt DESC, id DESC`.
- Search covers the entire accessible nondeleted collection, not its first 100
  rows. Persisted ADMIN/GESTOR access and GESTOR row restrictions remain intact.
- POST duplicate checks and the active-email unique constraint remain authoritative
  under races; no separate existence endpoint is introduced.
- Invitation metadata uses the existing live-invitation lookup per returned row.
  State/expiry filtering awaits agreed live-versus-history semantics and a
  count-safe query design; filtering a page in memory is not equivalent.

### Directory

- Filters: `q`, exact `legajo`, `status`, `role`, `createdFrom`, `createdTo`.
- `q` matches email OR concatenated full name using the entire normalized phrase,
  not independent tokens. Each name component uses Criteria `COALESCE(..., '')`.
  The actual schema/entity still require both names NOT NULL; this defensive
  expression does not introduce support for persisting null names.
- Account statuses: `PENDING_EMAIL`, `PENDING_COURSE`, `ACTIVE`, `DEACTIVATED`.
  Deleted users stay excluded, with one exception: deactivating an account soft-deletes it, so
  those rows are listed only when `status` explicitly includes `DEACTIVATED` (alone or with other
  statuses). A listing without that status never shows them, and a deleted row in any other status
  stays excluded. Role visibility, organization scope and every other filter still apply. Null
  legajos cannot match.
- Roles: `ADMIN`, `GESTOR`, `PROFESSOR`, `STUDENT`, upper case. `role` takes repeated or
  comma-separated values with the same parsing as `status` (trim, ignore empties,
  deduplicate); an unknown or lower-case role is a validation error (400).
- Sorts: `createdAt`, `email`, `status`, `role`, `name`. Name means first names, last names,
  then ID. Status and role sort by their persisted strings (role: `ADMIN`, `GESTOR`,
  `PROFESSOR`, `STUDENT`), not by a UI lifecycle or privilege rank.
- ADMIN sees all nondeleted accounts. Persisted GESTOR/PROFESSOR see the existing
  GESTOR/PROFESSOR staff subset; other roles are denied. There is no new ACTIVE-only
  rule. Existing row fields and downstream eligibility contracts are unchanged.
- `role` is ANDed with that visibility, so it only narrows the result. A GESTOR or
  PROFESSOR asking for `role=ADMIN` (or `STUDENT`) gets an empty page: not a 403, and
  no row or count outside their subset.

### Whitelist requests

- Filters: `email`, `status`, canonical UUID `requestedBy`, `createdFrom/To`,
  `expiresFrom/To`, `resolvedFrom/To`.
- States: `PENDING`, `APPROVED`, `REJECTED`, `EXPIRED`. Reads never expire an
  overdue PENDING row. Approval/rejection set `resolved_at`; pending/expired rows
  keep null. Resolution ranges exclude null; sorting follows MySQL null placement
  (first ascending, last descending). Requests have no `deleted_at` column.
- Sorts: `createdAt`, `email` (requested email), `status`, `expiresAt`, `resolvedAt`;
  default `createdAt DESC, id DESC`.
- Summary accepts the same filters, **not** `page`, `size`, `sort` or `direction`.
  One `GROUP BY status` uses the page's `RequestQuery` predicate over the entire
  matching dataset, including selected statuses, and fills absent states with zero:

```json
{"total_elements":0,"pending":0,"approved":0,"rejected":0,"expired":0}
```

Whitelist/request services share injected `ReviewerAuthorization`: one active
persisted actor lookup, ADMIN/GESTOR validation and actor reuse. Missing, deleted
and other-role actors retain access-denied semantics. Controller guards, service
checks, row visibility and operation-specific invitation rules remain independent.

### Own access history

Filters: `loggedFrom`, `loggedTo`, `country`, `city`. Country is a valid ISO-3166
alpha-2 code normalized uppercase and matched **exactly**; city is literal contains.
Null locations match only when no corresponding filter is supplied. Ordering is
fixed `loggedInAt DESC, id DESC`; no custom sort or IP/userId filter is accepted.
Owner isolation, person-only restriction, account gates, `retention_days`, deletion
and purge remain unchanged. The administrator history route is unchanged.

## 5. Database assumptions and performance limits

[The service database contract](SPEC-users-service.md) (section 6.0, DEC-20)
requires MySQL **8.4 LTS**, `utf8mb4` and `utf8mb4_0900_ai_ci`. Relevant Flyway DDL
declares that collation. `CollectionQueryPlanIT` verifies real MySQL version and
server/database/table/searched-column collations; behavior tests verify case/accent
insensitivity and escaping. Production supplies an external `DB_URL`: these tests
verify the supported schema, not the collation of an independently deployed server.
Under this contract, `LOWER()` is unnecessary; applying it everywhere is not a
justified portability or performance fix. A different collation is schema drift.

`LIKE '%text%'`, OR and concatenated-name searches may scan eligible rows and
filesort. A conventional B-tree cannot provide normal prefix-range access for a
leading wildcard. Diagnostic EXPLAIN queries mirror the principal Criteria
predicates, including name `COALESCE`; request/history indexes can still help other
filters. Synthetic fixtures and optimizer estimates are not production latency or
scale guarantees. Measure realistic workloads before changing search/index design.
Existing invitation metadata retains a page-bounded N+1 cost.

For the **two new page routes only**, offsets at or above **1,000,000** trigger a
filtered COUNT preflight before the content query. This is a cost heuristic, not a
maximum page/offset: a valid deep page remains accepted. Impossible pages retain
the established 400 out-of-range response without executing deep content SQL.
Ordinary pages add no preliminary COUNT. Legacy whitelist/history are unchanged.
Preflight itself can scan expensive filters, and valid deep pages and legacy deep
offsets remain potentially costly; this is bounded mitigation, not keyset paging.

Session pagination is deferred: Redis indexes expiration but display order is
last use, null last. There is no hard cardinality cap; limiting the expiration
index would produce incorrect pages. Complete reads and revoke-others operations
remain complete until a last-use index/storage contract is agreed.

## 6. Client integration

```http
GET /api/users/whitelist?email=outside-first-100&size=8&sort=email&direction=asc
GET /api/users/paged?q=Ana%20Maria&status=ACTIVE,,PENDING_EMAIL&page=0&size=8&sort=name
GET /api/users/paged?role=PROFESSOR,GESTOR&status=ACTIVE&sort=role&direction=asc
GET /api/users/whitelist/requests/paged?status=PENDING,&email=utn&page=0&size=20
GET /api/users/whitelist/requests/summary?status=PENDING
GET /api/users/me/access-history?country=ar&city=Cordoba&loggedFrom=2026-10-01T00:00:00Z
```

Whitelist administration should replace first-100 cache filtering with server
`email` search; directory/request consumers opt into the new pages and use server
totals/summary, not page-local counts. Pending badges use persisted PENDING counts.
History adds optional filters without changing retention/privacy. Identity
selectors retain selected identities across pages without inferring new eligibility.

Convert one-based UI pages to zero-based API pages. Response case conversion does
not convert query names. Send only supported keys, debounce/cancel searches, reset
page when filters change, requery after mutations and recover from stale pages.
All consumers must migrate before any future removal of legacy arrays.

## 7. Verification strategy

Run meaningful functional regressions RED, then GREEN, then refactor. Unit suites
cover raw-input budgets, empty/duplicate/invalid categories, scalar strictness,
explicit sorts, size precedence, overflow and preflight/no-preflight boundaries.
MySQL integration suites cover visibility, literal/case/accent search, UTC bounds,
stable ID ties, matching counts, page/summary agreement, schema/collation and
diagnostic plans. Statement-count tests verify actor reuse, one grouped summary
and no content query for impossible extreme pages.

`LegacyHttpCompatibilityIT` and `PaginatedCollectionCompatibilityIT` pin complete
arrays, legacy JSON/binding/extras, opt-in page reconstruction and complete Redis
sessions. `PaginationConfigurationIT` separates new and legacy size policies;
`OpenApiIT` pins the published API. Run **`./mvnw clean verify`** for unit/IT,
Flyway, Checkstyle, PMD and architecture checks. Reports remain under ignored
`target/`; no coverage percentage is inferred without a configured coverage gate.
Optional GeoIP-MMDB cases require the local database. Manual gateway/browser
acceptance belongs to the integration checklist, not automated-test evidence.
