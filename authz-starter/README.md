# TPI Authorization Starter

Independent Java 21 Maven library for servlet/MVC services. It evaluates effective
person permissions locally and isolates resource organizations. This directory is
not a module of the Users service build.

## Install and consume

From the repository root:

```sh
mvn -f authz-starter/pom.xml install
# If Maven is not installed, use ./mvnw instead of mvn.
```

In a consuming Spring Boot application:

```xml
<dependency>
    <groupId>ar.edu.utn.frc.tup.p4</groupId>
    <artifactId>authz-starter</artifactId>
    <version>0.1.0-SNAPSHOT</version>
</dependency>
<dependency>
    <groupId>org.aspectj</groupId>
    <artifactId>aspectjweaver</artifactId>
</dependency>
```

The host must already supply Spring Boot autoconfiguration, Spring MVC/AOP,
Jakarta Servlet, Jackson 3 and SLF4J 2. All library dependencies are provided and
optional: the starter does not bring framework versions into the host. Spring
Kafka is needed only for the optional listener. No Spring Security dependency,
JWT decoder, database, Redis, broker or HTTP call is required by the unit suite.

Provide a `ServiceTokenProvider` bean whose `token()` returns a raw service token
with Users audience and scope `users.authz.read`. Token acquisition, secure
storage and renewal belong to the host; never return a person's credential.
Set the Users base URL through deployment configuration. The HTTP source appends
`/internal/authz/users/{user_id}/permissions` and accepts the agreed snake_case
response. It forwards validated correlation headers and its own service token.
It uses the host's `RestClient.Builder` when available. The deployment must make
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
| `authz.connect-timeout` | `500ms` | HTTP connection timeout |
| `authz.read-timeout` | `2s` | HTTP read timeout |
| `authz.headers.principal-type` | `X-Principal-Type` | Gateway principal classification |
| `authz.headers.user-id` | `X-User-Id` | UUID of a person |
| `authz.headers.organization-id` | `X-Organization-Id` | Optional UUID; absent for platform accounts |
| `authz.headers.roles` | `X-User-Roles` | Comma-separated legacy roles |
| `authz.headers.request-id` | `X-Request-Id` | Platform correlation id |
| `authz.headers.traceparent` | `traceparent` | W3C correlation header |
| `authz.kafka.enabled` | `false` | Enable invalidation listener when Kafka is present |
| `authz.kafka.topic` | `users.events` | Agreed event topic |
| `authz.kafka.group-id` | unset | Required when enabled; unique for each running replica |
| `authz.kafka.auto-startup` | `true` | Start listener containers |

Example deployment properties:

```properties
authz.mode=shadow
authz.users-base-url=${USERS_AUTHZ_BASE_URL}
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
        organizations.require(row.organizationId());
        return row;
    }
}
```

Use the permission annotation on public Spring-managed methods or their class;
a method annotation overrides its class annotation. Calls must cross a Spring
proxy. Self-invocation, manually constructed objects, final classes and final
methods are outside Spring proxy enforcement. Use constructor injection.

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
organization is never treated as a platform account. Explicit `service` and
`assessment` principals bypass person permission evaluation; missing or unknown
principal context denies. See NOTES for assessment integration requirements.
The organization guard requires person context and does not bypass for service
credentials; autonomous calls must use the host's resource/scope policy.

## Organization isolation and errors

`ResourceOrgGuard` always runs, including `off` and `shadow`. Pass the organization
read from the resource row, never a body, query parameter or path organization.
A different organization, missing context or missing row organization produces a
generic 404. Platform accounts require a `SupportAccessChecker` bean that
validates a current, justified, audited support grant for the target organization;
the default checker denies. Merely holding an ADMIN role never bypasses isolation.

Throw `ResourceNotFoundException` for absent rows as in the example. The same
handler produces `application/problem+json` for missing rows and organization
mismatches, without exposing the resource organization. Permission denials return
403, never 401. Default types are the platform's
`https://tpi.utn.frc/errors/route-not-found` and
`https://tpi.utn.frc/errors/access-denied`. A host `AuthzProblemFactory` bean can
reuse its existing generic problems; keep missing and inaccessible responses
identical. Problem messages are user-facing Spanish text. The handler only
handles starter exceptions and leaves other host errors to the host.

## Cache, invalidation and logs

Cache entries are keyed by user UUID. At exactly TTL they refresh. If the source
fails, a prior snapshot can be used only while `age < TTL + stale-grace`. At the
exact grace boundary it denies. Failed lookups never extend freshness. HTTP 4xx
responses are definitive rejection: they discard the prior snapshot and deny
without stale fallback. Local sources may signal that with
`PermissionSourceRejectedException`; availability failures can throw
`UsersUnavailableException`. Snapshots must match both the requested user and the
caller's organization before their permissions can allow anything.

The bounded LRU cache coalesces simultaneous successful loads for the same user.
Loads for different users proceed independently; the load lock does not pin Java
21 virtual threads. Invalidation removes both cached and in-flight state. A
response superseded by invalidation or eviction denies with `cache_invalidated`;
the next request reloads. Failures are not negatively cached. A host `Clock` bean
is used when present, otherwise UTC system time is used.

The broker-independent `PermissionInvalidator` accepts an envelope with
`eventType=PERMISSIONS_CHANGED` and `payload`. `user` evicts one user;
`pack`, `organization`, `all` evict everything. Duplicate events are harmless.
Other event types are ignored. Malformed JSON or invalid permission payloads
conservatively clear everything and log only `authz.invalidation.malformed`.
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
| 21 | 4.0.0 (compile baseline) | 54 tests passed; `verify` passed |
| 21 | 4.1.1 | 54 tests passed |

See [docs/NOTES.md](docs/NOTES.md) for contract decisions, limitations and evidence.
