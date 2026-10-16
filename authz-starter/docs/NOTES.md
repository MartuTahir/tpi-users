# Contract notes and implementation evidence

## Scope and authority

Implemented for S1 and corrected after review R3-S in S2 on local branch
`feature/authz-starter` of the Users worktree. The artifact lives entirely under `authz-starter/`; it is an independent
Maven project and is not added to the service's parent build. No remote Git operation,
new repository, service source change, schema change or infrastructure change is
part of this delivery.

Sources read: the complete `docs/entregables/contrato-v0.md`, repository `AGENTS.md`
and `CLAUDE.md`, and the local SkillHub convention copies, especially
`backend-service-boundary.md`, `backend-service-integration.md`,
`project-quality-gate.md`, `api-gateway-contract-for-services-behind-it.md` and
`users-service-http-contract.md`. The referenced `contratos-api-gateway` and
`contratos-kafka` skill files are absent from those copies. This implementation
uses the explicit endpoint/event agreement and reads the existing Users
snake_case envelope (`event_type`), without changing its producer or contract.

## Decisions and explicit deviations

1. **Location:** current contract section 14 places the independent Maven starter
   in `tpi-users/authz-starter/`, on local branch `feature/authz-starter`, without
   creating a repository.
2. **Grace boundary:** freshness is `age < TTL`; stale fallback is
   `TTL <= age < TTL + grace`, measured from the last successful load's completion.
   Exactly `TTL + grace` denies. A failed refresh never resets either deadline.
3. **Failures:** runtime source availability failures may use an eligible stale
   snapshot. HTTP 4xx responses are definitive rejection and erase prior cached
   permissions, so a subsequent outage cannot revive them. Local sources can use
   `PermissionSourceRejectedException` for the same semantics. No exception cause
   or upstream response body is retained by HTTP source exceptions. The 4xx
   policy includes 401/403/404/429; 500/503, I/O failures, read timeouts, malformed
   JSON, empty bodies and invalid snapshots follow the availability policy. HTTP
   versions must be present non-negative JSON integers within Java `long` range;
   null/missing/fractional/string versions no longer coerce to a primitive value.
   A null organization remains valid for a platform account. No public Java API
   or valid wire format changed.
4. **Concurrency:** the cache is bounded by configurable LRU capacity, with one
   load at a time per user. A `ReentrantLock` avoids Java 21 virtual-thread pinning
   during network calls. Source loads hold no global cache lock. Invalidating or
   evicting a cell detaches its in-flight response; that request denies with
   `cache_invalidated`, and a later request reloads. No negative caching, background
   refresh, Caffeine dependency or failure backoff is introduced.
5. **Migration:** `off` and `shadow` apply any-match `legacyRoles`; an empty list
   means any valid person. A host `LegacyAuthorization` bean can supply its actual
   complex role policy. No role-to-permission catalogue is invented. The old
   person-role annotation should be replaced by the starter rule on a migrated
   endpoint; independent host method-security checks continue to apply otherwise.
   The advisor runs before default method-security advisors to observe shadow
   decisions. Spring proxy limitations are documented in README.
6. **Organization:** the guard is enforced in every mode. The organization UUID is
   supplied from the resource row by host code. Missing/malformed context and
   missing resource organization deny. A platform identity requires an explicit
   host support checker; it cannot rely on an ADMIN role. Checker failures deny.
   The starter does not implement support grant persistence, TTL, justification or
   auditing; the checker integration owns those requirements.
7. **Errors:** only starter exceptions are mapped by its advice. Absent rows and
   organization mismatch share `ResourceNotFoundException`, the same generic 404,
   and the existing platform `route-not-found` type. A host can override
   `AuthzProblemFactory` to exactly match its generic missing-row contract, and
   this adaptation is mandatory whenever the existing host response differs.
   README includes a shared builder with instance, request id and trace id; the
   host missing-row advice and the adapted starter factory must call the same
   builder. MVC tests compare the host exception path with a guard denial for the
   same URL/request id, including full JSON, status, type and content type. Default
   problem copy remains in the product's Spanish language under AGENTS rule 9;
   code, documentation, exceptions and logs are English. Permission rejection is
   403 with the existing `access-denied` type, never 401.
8. **Identity:** the existing gateway `X-Principal-Type` header distinguishes
   people and services. Explicit `service` and `assessment` values bypass only
   person permission evaluation; unknown/missing types deny. The guard still
   requires person context: resource-scoped autonomous/assessment operations use
   host scope/domain authorization. The assessment gateway mapping remains an
   integration question below. No token, cookie or Authorization input is parsed.
9. **Kafka:** only the canonical snake_case `event_type=PERMISSIONS_CHANGED`
   selects permission payloads from the existing Users envelope. A string
   discriminator must use the existing SCREAMING_SNAKE_CASE grammar. Valid
   unrelated event types are ignored before payload/scope inspection, preserving
   all cache entries. Duplicate permission events are idempotent. Invalid JSON, a
   non-object envelope, a missing/non-string/invalid discriminator, invalid scope
   or invalid user id conservatively clears the cache and emits only the fixed
   `authz.invalidation.malformed` warning, with no payload or exception. A
   camelCase-only `eventType` is not accepted as an alias: its missing canonical
   discriminator triggers that invalid-envelope policy, never selective scope
   handling. No producer or schema contract changed; the listener does not add
   envelope version or producer-identity restrictions.
10. **Fan-out:** a Kafka group id is required explicitly per running replica,
    because each in-memory cache must receive every invalidation. The dedicated
    string consumer copies the host connection/security configuration, disables
    auto commit and uses latest offsets for a new group. Process startup has an
    empty cache. Kafka classes are isolated in a conditional autoconfiguration;
    absence of Kafka or a disabled property leaves no listener.
11. **Observability:** fixed SLF4J key-value fields implement the eleven contract
    fields. Local Users calculations use source `users`. Role-only and guard
    decisions use `deny_no_source`, null permission version and zero age; guard
    permission is null. Expired-cache denials report the old cache age, with no
    authorizing version. No extra source enum is invented. The log encoder must
    retain SLF4J key-value pairs. The HTTP source reuses the host RestClient builder
    when available and forwards validated correlation. Kafka temporarily restores
    its correlation headers in MDC and restores prior MDC after handling.
12. **Request logs:** AGENTS calls for one request-summary line. The explicit S1
    contract additionally requires one event per authorization decision, and a
    shadow difference when applicable. The starter adds only these decision
    events; it does not add a duplicate request-summary filter. Multiple annotated
    rules and an organization guard in one request are separate decisions.
13. **Packaging:** Spring, Kafka, Jackson, Servlet, AspectJ and SLF4J dependencies
    are provided/optional. Consumers supply their own compatible stack; the
    starter adds no transitive framework version constraints. The Boot BOM version
    is overridable. JSON invalidation has its own `AuthzJsonAutoConfiguration`,
    conditional on `JsonMapper`; the local permission core works with Jackson
    filtered out and Kafka disabled. Configured HTTP JSON explicitly fails
    startup without Jackson, and opt-in Kafka requires the JSON invalidator bean.
    Discovery through `AutoConfiguration.imports` is covered by a host using only
    `@EnableAutoConfiguration`. JUnit 5.13.4 is deliberately used in tests,
    including on Boot versions whose test BOM selects a later JUnit generation.
14. **Quality scope:** the independent project's gate is
    `./mvnw -B -f authz-starter/pom.xml verify`. The unchanged root service gate
    includes database/broker Testcontainers integration suites and was not run:
    S1 forbids Docker and modifies only the independent library. Root Checkstyle,
    PMD, CI configuration, existing tests and production settings are untouched.

## Open questions and integration ownership

- **Users/Gateway:** the S1 effective-permission endpoint is
  `/internal/authz/users/{user_id}/permissions`; existing gateway conventions only
  expose `/api/users/**` without rewriting. The owner must confirm the route and
  deployment base URL before integration. This starter uses the requested path
  exactly, without inventing a gateway rewrite or a new public endpoint. Users
  must implement that endpoint and the `users.authz.read` scope; tests here use
  documented HTTP fixtures and are not a live integration claim.
- **Users/platform Kafka:** S1 selects `users.events` despite the draft contract's
  older open question about topic ownership. Confirm the final envelope version,
  producer validation policy, producer publication and per-replica group retention
  settings when integrating; no platform schema was changed here.
- **Gateway/correlation privacy:** request ids currently follow the agreed
  gateway grammar, which can admit values resembling names or IP addresses.
  Agree with Gateway whether the ban on personal data also covers client-chosen
  correlation values and whether Gateway must replace them with opaque ids.
  The starter does not unilaterally change correlation validation or propagation;
  this remains an open integration question.
- **Gateway/assessment owners:** local gateway convention copies define only
  `user` and `service` principal types. Confirm whether assessment traffic has an
  explicit `assessment` principal type or stays exclusively on separately secured
  assessment routes without person annotations. Unknown types deliberately deny.
- **Service owners:** wire trusted gateway headers, migrate legacy role policies,
  install the AOP runtime, use row-derived organizations, and align generic missing
  resource errors with `AuthzProblemFactory` when existing host responses differ.
- **Platform support owner:** provide the temporary, justified, audited
  `platform.support.access` checker before enabling platform support access.
- **Identity/artifact owners:** publication beyond local `install`, release
  repository credentials, ETag support and consumer rollout remain outside S1.
- **Operational cache policy:** service outages retry expired lookups on each
  request; per-user calls coalesce a successful load but failed waiters can each
  retry. Any backoff/circuit-breaker policy and async identity context require an
  explicit follow-up. Ordinary service/assessment requests continue under host
  scope policies and do not acquire person permissions implicitly.

## Review correction evidence

| R3-S finding | Change | Regression evidence |
|---|---|---|
| 1: Users envelope | Canonical `event_type`, unrelated-event filter before scope, safe invalid-envelope policy | `PermissionInvalidatorTest`: complete snake_case user/broad/foreign envelopes, duplicate delivery, camelCase rejection, invalid envelopes and payloads |
| 2: optional Jackson | Isolated conditional JSON configuration; explicit HTTP requirement | `AutoConfigurationTest`: local source with `FilteredClassLoader("tools.jackson")` and Kafka off; HTTP missing-Jackson startup error |
| 3: equivalent 404 | Required shared host problem builder documented with correlation | `MvcAuthorizationTest`: independent host missing-row exception/advice and adapted factory return the same complete problem on the same URL/request id |
| 4: boundaries | Strict HTTP version validation; regression coverage for the remaining boundaries | `HttpPermissionSourceTest`: 26 failure categories each cold and within grace, plus expired-grace/rejection persistence checks; `PermissionCacheTest`: version 18 completes before version 17 after user/global invalidation; `AutoConfigurationTest`: imports discovery; `MvcAuthorizationTest`: execution count 0 on denial and 1 on shadow allow |
| 5: location/privacy notes | Current section 14 location recorded without exception; gateway privacy question retained | Contract section 14 checked; repository scope and commit checks recorded below |

## Verification evidence

Java runtime: OpenJDK 21.0.12.1. Maven is not installed on PATH; the repository
wrapper is used. Maven runs are sequential, with no Docker, Testcontainers,
secrets, `.env`, SSH or live services.

S1 baseline executed sequentially on 2026-10-16 (before the review corrections):

| Command from repository root | Result |
|---|---|
| `./mvnw -B -f authz-starter/pom.xml test` | Boot 4.0.0: 54 tests, zero failures/errors/skips |
| `./mvnw -B -f authz-starter/pom.xml -Dspring-boot.version=4.1.1 test` | Boot 4.1.1: 54 tests, zero failures/errors/skips |
| `./mvnw -B -f authz-starter/pom.xml verify` | Boot 4.0.0: 54 tests passed; library JAR built |

Coverage includes modes and both shadow difference directions; initial cache hit
and miss; Users unavailable before/within/after grace; nanosecond TTL and grace
boundaries; zero grace; definitive rejection; LRU capacity; per-user and global
invalidation racing a load; 32 concurrent virtual-thread requests with an
independent user load; each event scope and duplicates; malformed event handling;
same/different organization; unsupported platform access; support grant success
and failure; absent/malformed context; MVC permission enforcement and identical
404 responses on the same resource URL; all decision fields and absence of
personal data; optional Kafka classpath behavior; stopped listener registration;
Kafka correlation restoration; HTTP token/path/schema/correlation fixtures; local
source override; Spring service/class proxies and property validation.

Raw build output is retained only under ignored `authz-starter/target/`.
Repository scope and whitespace checks are performed against the staged change
and `origin/develop...HEAD` before reporting completion; the root service POM,
source, deployment files and ignore rules remain unchanged.

S2 corrected-suite validation executed sequentially on 2026-10-16:

| Command from repository root | Result | Ignored output |
|---|---|---|
| `./mvnw -B -f authz-starter/pom.xml test` | Boot 4.0.0: 127 tests, zero failures/errors/skips; BUILD SUCCESS | `target/s2-boot-4.0.0-test.log` |
| `./mvnw -B -f authz-starter/pom.xml -Dspring-boot.version=4.1.1 test` | Boot 4.1.1: 127 tests, zero failures/errors/skips; BUILD SUCCESS | `target/s2-boot-4.1.1-test.log` |
| `./mvnw -B -f authz-starter/pom.xml verify` | Boot 4.0.0: 127 tests, zero failures/errors/skips; BUILD SUCCESS and library JAR built | `target/s2-verify.log` |

The HTTP matrix has 52 invocations across 26 failure categories with both empty
and expired-within-grace caches. Network failures are simulated using I/O and
socket-timeout exceptions in `MockRestServiceServer`; no live upstream or broker
integration is claimed. The 404 regression models a host's existing missing-row
contract and proves response equivalence for that integration fixture; each
consumer still needs its own mandatory shared-builder integration and test.

S2 repository checks: `git diff --check` and the staged whitespace check pass;
all changes in this delivery and in `origin/develop...HEAD` are inside
`authz-starter/`. Local commit subjects are English and carry no tooling
attribution or session identifiers. No push, fetch, checkout or PR was performed.
