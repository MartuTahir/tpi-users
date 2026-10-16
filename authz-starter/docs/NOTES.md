# Contract notes and implementation evidence

## Scope and authority

Implemented for task S1 in the local `feature/authz-starter` branch of the Users
worktree. The artifact lives entirely under `authz-starter/`; it is an independent
Maven project and is not added to the service's parent build. No remote Git operation,
new repository, service source change, schema change or infrastructure change is
part of this delivery.

Sources read: the complete `docs/entregables/contrato-v0.md`, repository `AGENTS.md`
and `CLAUDE.md`, and the local SkillHub convention copies, especially
`backend-service-boundary.md`, `backend-service-integration.md`,
`project-quality-gate.md`, `api-gateway-contract-for-services-behind-it.md` and
`users-service-http-contract.md`. The referenced `contratos-api-gateway` and
`contratos-kafka` skill files are absent from those copies. This implementation
uses the explicit S1 endpoint/event agreement and the existing Users envelope
shape without defining a new platform contract.

## Decisions and explicit deviations

1. **Location:** contract section 14 mentions a separate repository. The explicit
   S1 instruction overrides that: this delivery is a nested local Maven project.
2. **Grace boundary:** freshness is `age < TTL`; stale fallback is
   `TTL <= age < TTL + grace`, measured from the last successful load's completion.
   Exactly `TTL + grace` denies. A failed refresh never resets either deadline.
3. **Failures:** runtime source availability failures may use an eligible stale
   snapshot. HTTP 4xx responses are definitive rejection and erase prior cached
   permissions, so a subsequent outage cannot revive them. Local sources can use
   `PermissionSourceRejectedException` for the same semantics. No exception cause
   or upstream response body is retained by HTTP source exceptions.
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
   `AuthzProblemFactory` to exactly match its generic missing-row contract. Default
   problem copy remains in the product's Spanish language under AGENTS rule 9;
   code, documentation, exceptions and logs are English. Permission rejection is
   403 with the existing `access-denied` type, never 401.
8. **Identity:** the existing gateway `X-Principal-Type` header distinguishes
   people and services. Explicit `service` and `assessment` values bypass only
   person permission evaluation; unknown/missing types deny. The guard still
   requires person context: resource-scoped autonomous/assessment operations use
   host scope/domain authorization. The assessment gateway mapping remains an
   integration question below. No token, cookie or Authorization input is parsed.
9. **Kafka:** only `eventType=PERMISSIONS_CHANGED` and `payload` are consumed from
   the existing envelope. Unrelated event types are ignored. Duplicate events are
   idempotent. Malformed JSON, invalid scope or invalid user id conservatively
   clears the cache and emits a fixed warning without payload or exception. This
   avoids a framework error handler logging raw records. The listener does not
   freeze an envelope version or producer identity that S1 does not specify.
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
    is overridable. JUnit 5.13.4 is deliberately used in tests, including on Boot
    versions whose default test BOM selects a later JUnit generation.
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

## Verification evidence

Java runtime: OpenJDK 21.0.12.1. Maven is not installed on PATH; the repository
wrapper is used. Maven runs are sequential, with no Docker, Testcontainers,
secrets, `.env`, SSH or live services.

Executed sequentially on 2026-10-16:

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
