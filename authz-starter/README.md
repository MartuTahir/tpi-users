# TPI Authorization Starter

Independent Java 21 Maven library for servlet/MVC services. It evaluates effective
person permissions locally and isolates resource organizations for person, platform,
service and assessment callers. Version 0.2.0 also denies service identities unless
an endpoint explicitly declares a matching `serviceScopes` entry and provides a
shared organization-aware service-token provider. This directory is not a module
of the Users service build.

## Install and consume

Consumer repositories do not install the starter: they check in a file-based Maven
repository under `.mvn/tpi-libs/` produced by `scripts/package-vendor-repo.sh` from a
release tag (`authz-starter-vX.Y.Z`) and declare it in their `pom.xml`:

```xml
<repository>
    <id>tpi-libs</id>
    <url>file://${maven.multiModuleProjectDirectory}/.mvn/tpi-libs</url>
    <releases><enabled>true</enabled><checksumPolicy>fail</checksumPolicy></releases>
    <snapshots><enabled>false</enabled></snapshots>
</repository>
```

Verify the vendored files with `cd .mvn/tpi-libs && sha256sum --check SHA256SUMS`.
A published version is never rebuilt; fixes ship as a new patch version.

From a clean, committed Users worktree, run `./authz-starter/scripts/package-vendor-repo.sh`.
It verifies both starter variants and writes Maven JARs, POMs and checksums to
`authz-starter/target/tpi-libs/`. The script deploys only to that local file
repository; copy those generated files into a consumer's `.mvn/tpi-libs/` when
that microservice adopts the release. Run it offline after dependencies and
plugins are cached with `MAVEN_ARGS="-o -T 1"`.

For local development of the starter itself, from the repository root:

```sh
mvn -f authz-starter/pom.xml install
# If Maven is not installed, use ./mvnw instead of mvn.
```

In a consuming Spring Boot application:

```xml
<dependency>
    <groupId>ar.edu.utn.frc.tup.p4</groupId>
    <artifactId>authz-starter</artifactId>
    <version>0.2.0</version>
</dependency>
<dependency>
    <groupId>org.aspectj</groupId>
    <artifactId>aspectjweaver</artifactId>
</dependency>
```

The host must already supply Spring Boot autoconfiguration, Spring MVC/AOP,
Jakarta Servlet and SLF4J 2. All library dependencies are provided and optional:
the starter does not bring framework versions into the host. Jackson 3
(`tools.jackson.databind.json.JsonMapper`) is required for HTTP JSON and the
invalidation parser, and Spring Kafka is needed only for the optional listener.
A local `PermissionSource` with Kafka disabled needs no Jackson parser. An
explicit HTTP configuration fails startup without Jackson; an enabled Kafka
listener requires the JSON invalidator bean and fails startup if it is absent.
No Spring Security dependency, JWT decoder, database, Redis, broker or HTTP call
is required by the unit suite.

The starter can auto-configure `HttpServiceTokenProvider` when the service-token
properties below and a Micrometer `MeterRegistry` are present. It can also be
provided as a `ServiceTokenProvider` bean by the host. Set the Users base URL through deployment configuration. The HTTP source appends
`/internal/authz/users/{user_id}/permissions` and accepts the agreed snake_case
response. It requests a token for audience `users-service` and scope `users.authz.read`,
forwards validated correlation headers and its own service token, and uses the host's
`RestClient.Builder` when available. The deployment must make
that agreed internal endpoint reachable; see the routing question in NOTES.

Users itself supplies a local calculation instead:

```java
@Bean
PermissionSource permissions(EffectivePermissionService service) {
    return service::calculate; // calculate(UUID) returns PermissionSnapshot
}
```

A host `PermissionSource` suppresses the HTTP source. Active modes fail startup
if neither a local source nor HTTP configuration and token provider are present.
The default `off` mode needs no source.

## Configuration

| Property | Default | Meaning |
|---|---|---|
| `authz.mode` | `off` | `off`, `shadow`, `on` |
| `authz.cache.ttl` | `60s` | Fresh lifetime; must be positive |
| `authz.cache.stale-grace` | `5m` | Additional stale lifetime after TTL; zero allowed |
| `authz.cache.max-entries` | `10000` | Positive LRU capacity |
| `authz.users-base-url` | unset | Deployment-supplied Users base URL |
| `authz.catalog-path` | unset | Optional path of the generated `permissions.json`; when set, every `@RequirePermission` code must be declared in it or the application does not start |
| `authz.connect-timeout` | `500ms` | HTTP connection timeout |
| `authz.read-timeout` | `2s` | HTTP read timeout |
| `authz.headers.principal-type` | `X-Principal-Type` | Gateway principal classification |
| `authz.headers.service-scopes` | `X-Service-Scopes` | Comma or whitespace separated service scopes from the trusted gateway |
| `authz.headers.user-id` | `X-User-Id` | UUID of a person |
| `authz.headers.organization-id` | `X-Organization-Id` | Optional UUID; absent for platform accounts |
| `authz.headers.roles` | `X-User-Roles` | Comma-separated legacy roles |
| `authz.headers.delegated-user` | `X-Delegated-User` | Actor for an authenticated service call only |
| `authz.headers.attempt-id` | `X-Attempt-Id` | Assessment attempt identifier |
| `authz.headers.request-id` | `X-Request-Id` | Platform correlation id |
| `authz.headers.traceparent` | `traceparent` | W3C correlation header |
| `authz.service-token.url` | unset | Full Users URL for `POST /api/users/public/auth/token` |
| `authz.service-token.client-id` | unset | Service client id for `client_credentials` |
| `authz.service-token.client-secret` | unset | Service client secret; inject from deployment secret storage |
| `authz.service-token.cache-max-entries` | `1000` | Positive LRU token cache capacity |
| `authz.kafka.enabled` | `false` | Enable invalidation listener when Kafka is present |
| `authz.kafka.topic` | `users.events` | Agreed event topic |
| `authz.kafka.group-id` | unset | Required when enabled; unique for each running replica |
| `authz.kafka.auto-startup` | `true` | Start listener containers |

Example deployment properties:

```properties
authz.mode=shadow
authz.users-base-url=${USERS_AUTHZ_BASE_URL}
authz.service-token.url=${USERS_TOKEN_URL}
authz.service-token.client-id=${USERS_CLIENT_ID}
authz.service-token.client-secret=${USERS_CLIENT_SECRET}
authz.kafka.enabled=true
authz.kafka.group-id=${spring.application.name}-authz-${INSTANCE_ID}
```

Each replica has its own cache and **must receive every invalidation**. Sharing a
consumer group across replicas would deliver an event to only one cache. Supply
an instance-unique group id. The listener creates a dedicated string-deserializing
consumer factory from the host `ConsumerFactory` configuration, preserving its
connection/security settings. It starts at latest offsets for new groups;
process restarts begin with an empty cache. No broker is started by this project.

## Annotate a controller or service

The following controller assumes `CohortRepository` and `Cohort` are host types:

```java
@RestController
class CohortController {
    private final CohortRepository cohorts;
    private final ResourceOrgGuard organizations;

    CohortController(CohortRepository cohorts, ResourceOrgGuard organizations) {
        this.cohorts = cohorts;
        this.organizations = organizations;
    }

    @GetMapping("${app.api.private-path}/cohorts/{id}")
    @RequirePermission(value = "course.cohort.read", legacyRoles = {"PROFESSOR", "GESTOR"})
    public Cohort read(@PathVariable UUID id) {
        Cohort row = cohorts.findById(id).orElseThrow(ResourceNotFoundException::new);
        organizations.require(row, Cohort::organizationId);
        return row;
    }
}
```

Use the permission annotation on public Spring-managed methods or their class;
a method annotation overrides its class annotation. Calls must cross a Spring
proxy. Self-invocation, manually constructed objects, final classes and final
methods are outside Spring proxy enforcement. Use constructor injection.

At startup every code is checked: it must be three lowercase parts, and, with `authz.catalog-path`, declared in the
catalogue. A typo fails the boot, not the first request.

`serviceScopes` is a separate declaration for a service identity. It is an
explicit endpoint-to-scope mapping; the starter never infers a scope from the
permission code, endpoint path, method name or audience. The evaluator allows a
service only when the endpoint declares one or more scopes and `X-Service-Scopes`
contains at least one of them. An absent declaration, missing scope, `legacyRoles`
or `ROLE_MS` alone denies with the regular 403 problem response. `assessment`
continues to bypass person permission evaluation, and person behavior is unchanged.

```java
@PreAuthorize("hasAuthority('course.cohort.read') and hasRole('MS')")
@RequirePermission(value = "course.cohort.view", serviceScopes = "course.cohort.read")
public Cohort read(UUID id) { ... }
```

Here `course.cohort.view` is the person's permission and `course.cohort.read`
is the service scope; their relationship exists only because the endpoint
declares both values. Matching names are never interpreted as a mapping.

At startup, declared `serviceScopes` must be a subset of the scope authorities
found in that endpoint's `@PreAuthorize` expression when it declares any. The
check reads `@PreAuthorize` reflectively, so the starter does not add a Spring
Security dependency.

### Service endpoint architecture test

The starter publishes `ServiceEndpointArchitecture.assertServiceScopesDeclared`
for host repositories. Call it from a test that loads the application's real
Spring MVC context. It enumerates every registered HTTP mapping, resolves method
and class `@PreAuthorize` / `@RequirePermission`, and fails when a scope or
service-role accessible endpoint lacks `serviceScopes`. Pass a named exception
map for deliberately public or service-orgless routes; values use exact
`"HTTP_METHOD /path-pattern"` mapping identifiers, and stale exceptions fail.

```java
@SpringBootTest
class ServiceScopeArchitectureTest {
    @Autowired ApplicationContext context;

    @Test void everyServiceRouteHasAnExplicitScopeRule() {
        ServiceEndpointArchitecture.assertServiceScopesDeclared(context, Map.of(
                "public-service-discovery", "GET /api/catalog/public"
        ));
    }
}
```

The host owns the exception names and routes. Include only actual PUBLIC or
SERVICE_ORGLESS mappings that intentionally need no service scope.

A route guarded by `isAuthenticated()` or `permitAll()` counts as
service-reachable, because a gateway-authenticated service principal satisfies
both. The check fails closed: such a route must declare `serviceScopes` or be
named as an exception unless the expression is a pure conjunction (no `or`)
that also requires a positive role or authority, e.g.
`isAuthenticated() and hasRole('ADMIN')`, which stays person-only. A negated
guard (`isAuthenticated() and !hasRole('ADMIN')`), a second generic call
(`isAuthenticated() and permitAll()`) or any `or` branch keeps the route
service-reachable. The same goes for any form the helper cannot prove, such as
textual `not hasRole('ADMIN')` or `hasRole('ADMIN') == false`: it fails closed.
A pure conjunction that negates the service role (`isAuthenticated() and !hasRole('MS')`)
excludes services and stays person-only. Routes with no `@PreAuthorize` at all are still skipped by
this check because their policy lives elsewhere.

### Shared service token provider

The public API is
`String token(String audience, Collection<String> scopes, UUID onBehalfOf, UUID organizationId)`.
Scopes are trimmed, deduplicated and sorted before they form both the request and
cache key. The complete key is `(audience, sorted scopes, on_behalf_of,
organization_id)`, so neither organization nor delegated actor tokens are shared.
The provider posts to the configured Users URL with the existing JSON fields
`client_id`, `client_secret`, `grant_type`, `scope`, `audience`, and optional
`on_behalf_of`; it adds optional `organization_id` in snake_case as a UUID only
when supplied. With no organization, that field is omitted. The Users issuer must
accept this optional field and emit the corresponding organization claim.

The provider reads the signed token's `exp` claim and stops serving it locally at
`exp - 30 seconds`. Concurrent misses for one key share a single HTTP request;
the bounded LRU evicts least-recently-used entries. Micrometer reports only
cache outcomes, issuance/failure counts and cache size under
`authz.service.token.*`; tags and logs never contain tokens. The provider emits a
fixed warning on failed issuance without logging request data, credentials or the
upstream response body.

### Upgrade from 0.1.0

Service authorization changes incompatibly in 0.2.0: services now receive 403
unless the endpoint explicitly declares a matching `serviceScopes` entry. Update
each host microservice as follows:

1. Change the starter coordinate to `0.2.0` (`authz-starter` for Boot 4 or
   `authz-starter-boot3` for Boot 3).
2. Add the service scopes that the endpoint's `@PreAuthorize` explicitly accepts.
   Review audiences and client scopes separately; no scope mapping is inferred.
3. Add the `ServiceEndpointArchitecture` test above and name exact PUBLIC or
   SERVICE_ORGLESS exceptions.
4. Replace the old zero-argument `ServiceTokenProvider.token()` implementation
   with the shared provider or an implementation of the tuple-based API. Configure
   the token URL and service credentials through deployment properties.
5. Configure the Users issuer version that accepts optional `organization_id`
   before requesting organization-bound service tokens.

Do not enable service routes until the architecture test passes and the host's
client registry grants each declared scope to the corresponding audience.

Mark a reversal, an export or a download with `sensitive = true`: with Users unreachable it denies at once and never uses
the stale grace (fresh entries younger than the TTL still serve). Revalidate the permission yourself when a queued job
executes and when its result is downloaded.

`off` applies the legacy role decision without requesting permissions. `shadow`
calculates permissions, applies the legacy decision and emits `authz.shadow.diff`
only when they differ. `on` applies permissions, independent of legacy roles.
`legacyRoles` uses any-match semantics; an empty list means any valid person,
matching an endpoint with no additional role restriction. Provide a
`LegacyAuthorization` bean for a more complex existing policy. Replace the
migrated endpoint's old person-role annotation with `legacyRoles`; retaining an
independent `@PreAuthorize` role restriction will continue restricting `on` mode.
Keep host authentication and service/assessment scope security in place.

Identity comes exclusively from trusted gateway headers. `user` requires a valid
UUID and a valid organization UUID when that header is present. A malformed
organization is never treated as a platform account. Explicit `service` principals
use `serviceScopes`; `assessment` continues to bypass person permission evaluation.
Missing or unknown principal context denies person permission evaluation. The host creates typed
`CallerContext` values only after validating the gateway identity, service token,
or assessment attempt. Scope checks stay separate from person permissions.

## Organization isolation and errors

`ResourceOrgGuard` always runs, including `off` and `shadow`. Resolve ownership from
the persisted resource or its persisted parent, never a body, query parameter or
path organization. A different organization, missing context, missing row or
missing parent produces a generic 404. Add `AuthzProblemFactory` integration so
this response exactly matches the host's missing-row response.

The default `AuthzErrorResponder` preserves the starter's `ProblemDetail` bodies
and `application/problem+json` content type; `AuthzProblemFactory` can still
customize those problems. A host that owns a different error format can provide
an `AuthzErrorResponder` bean to return its complete 404 and 403 responses:

```java
@Component
class MarketAuthzErrorResponder implements AuthzErrorResponder {
    @Override public ResponseEntity<?> notFound() {
        return error(HttpStatus.NOT_FOUND, ErrorApi.of("RESOURCE_NOT_FOUND"));
    }
    @Override public ResponseEntity<?> denied() {
        return error(HttpStatus.FORBIDDEN, ErrorApi.of("PERMISSION_DENIED"));
    }
    private ResponseEntity<ErrorApi> error(HttpStatus status, ErrorApi body) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(body);
    }
}
```

`ErrorApi` is a host type; its fields, including request correlation data, are
serialized as the body supplied by the responder.

For a direct person request, `require(row, Cohort::organizationId)` reads the
validated gateway identity. Other caller kinds use a typed context from the host's
authentication adapter:

```java
CallerContext caller = CallerContext.person(AuthzIdentity.current(properties.getHeaders()));
organizations.require(caller, cohortRow, Cohort::organizationId);

// For a child without its own organization_id, load its parent from the persisted child reference.
organizations.requireViaParent(caller, activityRow,
        row -> courseRepository.findById(row.courseId()).orElse(null),
        Course::organizationId);

// On create, assign organization_id from the loaded parent, then check every cross-reference.
UUID organizationId = organizations.organizationFromParent(caller, parentCourse, Course::organizationId);
organizations.requireSameOrganization(caller, parentCourse, Course::organizationId,
        referencedResource, Resource::organizationId);
```

For a new row, persist the value returned by `organizationFromParent`; do not
copy an organization from the request. `requireSameOrganization` returns the same
generic 404 if two persisted references belong to different organizations.

`PERSON` compares the row to `X-Organization-Id`. `SERVICE` has no caller
organization: it uses the row's organization and its service scope. Build it only
after verifying the service credential and scope; `X-Delegated-User` is accepted
only on that service-authenticated path:

```java
CallerContext caller = CallerContext.service("course-service", verifiedScopes,
        delegatedUserIdFromXDelegatedUser, correlationIdentity);
caller.requireScope("course.cohort.read");
organizations.require(caller, cohortRow, Cohort::organizationId);
if (caller.actsOnBehalfOfPerson()) {
    permissions.requireDelegatedActor(caller, cohortRow.organizationId(),
            "course.cohort.read", false);
}
```

`X-Delegated-User` must come from the service-to-service request after gateway
validation. The gateway continues to clear client-supplied identity headers.
Autonomous service work has no delegated user. For an attributed action, call
`requireDelegatedActor` against the row organization; a delegated user from a
different organization gets the same 404 as a missing row, and a missing person
permission gets 403. The destination's service scope is still required in either
case.

`PLATFORM` callers must carry the organization and support marker from a validated
support session. Supply a `SupportGrantPermissionChecker` that checks Users' current
`platform.support.access` grant, including its organization, reason, expiry and
revocation, on every call. Users remains the authority for the audited grant; the
starter default denies and it never caches a positive grant. An ADMIN role alone
does not grant data access. For `ASSESSMENT`, resolve the attempt row from
`X-Attempt-Id`, build the context with that row's organization and verified scopes,
then call `requireAssessmentAttempt`. Bind each assessment-owned resource with
`requireAssessmentResource` using attempt id and organization resolvers from its
persisted row or parent. Generic `require` and `queryOrganization` reject an
assessment context until it has been bound to its attempt. Use
`queryAssessmentOrganization` before a page/count query and include the attempt id
in the repository predicate; use `captureAssessmentAsyncContext` for queued work.
Neither the id nor organization comes from the request body.

For lists, call `queryOrganization` before the repository executes its page and
count queries, then apply the returned organization in the database predicate.
For a person this is the validated token organization; for a service it must be
resolved from a persisted parent or queued context. For assessment, validate the
persisted attempt and include its id in the query, using
`queryAssessmentOrganization` for its organization. Do not page first and filter
the returned rows afterward.

When a request becomes a job, callback or queued event, persist an
`OrganizationJobContext` with the organization, actor if attributed, resource ids
and idempotency key:

```java
var jobContext = organizations.captureAsyncContext(caller, cohortRow,
        Cohort::organizationId, Set.of(cohortRow.id()), idempotencyKey);
queue.enqueue(jobContext);

// The worker authenticates as itself, loads the persisted row, and checks the saved context.
var worker = CallerContext.service("course-worker", verifiedWorkerScopes, null, correlationIdentity);
worker.requireScope("course.cohort.write");
organizations.requireAsyncContext(worker, jobContext, cohortRow.id(), cohortRow,
        Cohort::organizationId);
```

Workers and callbacks use their own service credential, never the originating
person JWT. Validate the actor's permission when enqueuing; revalidate it at
execution and download for sensitive operations. Preserve `organization_id`,
`actor_user_id` when attributed, the resource ids and the idempotency key on retry.

**Required integration step:** align the organization guard's 404 with the host's
missing-row handler before enabling protected resource routes. Status, type,
content type and the complete JSON (title, detail, instance and correlation fields)
must match for the same URL and request id. A different body can reveal that a row
exists. Keep the host's missing-row exception if it already has one, and provide
an `AuthzProblemFactory` bean that delegates to the **same problem builder** as
that handler. For example, this shared builder includes correlation fields:

```java
@Bean
AuthzProblemFactory authzProblemFactory(AuthzProperties properties) {
    return new AuthzProblemFactory() {
        @Override public ProblemDetail notFound() {
            return hostMissingRowProblem(properties);
        }
    };
}

// The host's existing missing-row exception handler must also call this builder.
ProblemDetail hostMissingRowProblem(AuthzProperties properties) {
    var request = ((ServletRequestAttributes)
            RequestContextHolder.currentRequestAttributes()).getRequest();
    var identity = AuthzIdentity.current(properties.getHeaders());
    var problem = ProblemDetail.forStatusAndDetail(
            HttpStatus.NOT_FOUND, "El registro solicitado no existe.");
    problem.setTitle("Registro no encontrado");
    problem.setType(URI.create("https://tpi.utn.frc/errors/route-not-found"));
    problem.setInstance(URI.create(request.getRequestURI()));
    if (identity.requestId() != null) { problem.setProperty("request_id", identity.requestId()); }
    if (identity.traceId() != null) { problem.setProperty("trace_id", identity.traceId()); }
    return problem;
}
```

Use the host's exact type, copy and correlation policy in that shared builder,
and return `application/problem+json` from its missing-row handler. Add an MVC
regression comparing both complete responses for the same URL and request id.
If the host uses the starter defaults for missing rows, it can throw
`ResourceNotFoundException` as in the controller example and use the same starter
handler for both cases; verifying equality is still mandatory.

Permission denials return 403, never 401. Default types are the platform's
`https://tpi.utn.frc/errors/route-not-found` and
`https://tpi.utn.frc/errors/access-denied`. Problem messages are user-facing
Spanish text. The handler handles starter exceptions and leaves other host
errors to the host.

## Cache, invalidation and logs

Cache entries are keyed by `(user_id, organization_id)`; a user invalidation removes
all organization partitions for that user. At exactly TTL they refresh. If the source
fails, a prior snapshot can be used only while `age < TTL + stale-grace`. At the
exact grace boundary it denies. Failed lookups never extend freshness. HTTP 4xx
responses (including 401/403/404/429) are definitive rejection: they discard the
prior snapshot and deny without stale fallback. I/O errors, read timeouts, HTTP
5xx, empty/malformed JSON and invalid snapshots are availability failures: they
deny with an empty cache and may use stale permissions within grace. A version
must be a present, non-negative JSON integer representable as a Java `long`;
null, missing, string and fractional versions are invalid. Only the organization
may be null for a platform account; the user and permission set must be present
and non-null, with no null permission elements. Local sources may signal
rejection with
`PermissionSourceRejectedException`; availability failures can throw
`UsersUnavailableException`. Snapshots must match both the requested user and the
caller's organization before their permissions can allow anything.

The bounded LRU cache coalesces simultaneous successful loads for the same
user/organization pair. Loads for different pairs proceed independently; the load lock does not pin Java
21 virtual threads. Invalidation removes both cached and in-flight state. A
response superseded by invalidation or eviction denies with `cache_invalidated`;
the next request reloads. Failures are not negatively cached. A host `Clock` bean
is used when present, otherwise UTC system time is used.

The broker-independent `PermissionInvalidator` reads the existing Users
snake_case envelope, for example:

```json
{
  "event_id": "44444444-4444-4444-8444-444444444444",
  "event_type": "PERMISSIONS_CHANGED",
  "event_version": 1,
  "timestamp": "2026-10-16T12:00:00Z",
  "producer": "tema-01-users-service",
  "payload": { "scope": "user", "user_id": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa" }
}
```

Only the canonical `event_type` discriminator selects `PERMISSIONS_CHANGED`;
`eventType` is not an alias. `user` evicts one user;
`pack`, `organization`, `all` evict everything. Duplicate events are harmless.
Other valid event types are ignored before inspecting their payload or scope,
preserving every cached user. Malformed JSON, a non-object envelope, a missing,
non-string or invalid `event_type` (including a camelCase-only envelope), or an
invalid permission payload conservatively clear everything and log only
`authz.invalidation.malformed`. This safe invalid-envelope policy does not accept
camelCase as a permission event or impose a new producer/schema-version contract.
Kafka correlation headers are restored in MDC during handling and then restored
to their previous values.

Each evaluated rule or organization guard emits one `authz.decision` SLF4J event
with the eleven contract fields. Configure the host log encoder to retain SLF4J
key-value pairs (for example a pattern with `%kvp`). `authz.shadow.diff` adds
`role_decision` and `permission_decision`; it is absent when decisions agree.
Permission lookup origins are `users`, `cache`, `stale_cache`, `deny_no_source`.
A local Users calculation uses origin `users`. Role-only and organization-only
decisions have no permission source/version and use `deny_no_source`, including
allows. The permission field is null for an organization-only decision. Expired
snapshot denials retain cache age but do not report an authorizing version.

Logs contain no token, cookie, Authorization header, email, name, IP, request body,
upstream body or raw invalidation payload. Organization denials log only the
caller's organization. Correlation values are validated against the platform
request-id grammar and W3C traceparent grammar before propagation/logging.

## Verification and compatibility

Run sequentially from the repository root:

```sh
./mvnw -B -f authz-starter/pom.xml test
./mvnw -B -f authz-starter/pom.xml -Dspring-boot.version=4.1.1 test
./mvnw -B -f authz-starter/pom.xml verify
```

The independent starter gate is `verify`; the parent service build is not invoked.
Tests use JUnit 5, injected clocks, mocked HTTP and stopped Kafka containers.
They require neither Docker nor external services.

| Java | Spring Boot | Result |
|---|---|---|
| 21 | 4.0.0 | 143 tests passed; M6 `verify` passed and built the library JAR |
| 21 | 4.1.1 | 127 tests passed (S2 baseline, before M6) |

The 4.1.1 result is the prior S2 baseline and was not rerun for M6. See
[docs/NOTES.md](docs/NOTES.md) for contract decisions, limitations and evidence.
