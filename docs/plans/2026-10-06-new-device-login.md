# NEW_DEVICE_LOGIN - login from a new device or place

> Taiga task **#4189** (6 h, `tpi-users`) - HU **#4076** *Notificaciones de seguridad por email* - Epic **#13** (Kafka).
> **Producer side only.** The email is rendered by the notifications service, which is
> tasks **#4190** and **#4191** in `tpi-notifications`. Kafka is the boundary between
> the two repos; this plan stops at the outbox row.

## 1. Goal

Right after a login completes its second factor, detect whether the user is logging
in from a device or a place never seen for that account, and - if so - enqueue a
`NEW_DEVICE_LOGIN` event in the transactional outbox **in the same transaction as the
login**, for the poller to publish to Kafka.

The login must never be slowed down or blocked by this: the detection is a cheap
in-memory/DB read, and any failure is swallowed (best-effort), exactly like the
access-history write of HU #4068.

## 2. Decision - what counts as "new"

A login **publishes** when the device is new **or** the place is new:

- **device** = the raw `User-Agent` header.
- **place** = `(country, city)` derived from the client IP through `GeoLocator`.
- `deviceIsNew` = there is **no** previous active login row with the same `User-Agent`.
- `placeIsNew` = there is **no** previous active login row with the same `(country, city)`.
- **publish if `deviceIsNew || placeIsNew`.**

Two guards keep this from being noise:

- A login with **no usable IP** is ignored (nothing to judge), like `recordAsync` does.
- An **unknown place** (`country == null`, e.g. no `.mmdb` database loaded, or a
  private IP) is **not** treated as "new". Otherwise every login would publish as soon
  as the geo database is missing, which would spam the owner. With no location signal
  the decision falls back to the device alone.
- A **null `User-Agent`** is not a "new device" signal either (same reasoning).

The current login's own row cannot create a false negative: the history write is
queued to run **after commit** (HU #4068), so when the detection query runs inside the
login transaction the current row does not exist yet.

## 3. Architecture - why the call lives where it does

- **`auth/` may only reach `users/` through `CredentialService`** (the module boundary
  is pinned by `ArchitectureTest`). So the detection logic lives in `users/` and is
  exposed on `CredentialService`; `AuthService` just calls it.
- **The publish must happen inside the login transaction.** `AccountEventPublisher.publish`
  is `@Transactional(propagation = MANDATORY)` (non-negotiable #8: the outbox row is
  written atomically with the data change). The async history write runs *after* commit,
  outside any transaction, so it cannot host the publish. The hook is
  `AuthService.verifyTwoFactor(...)`, which is `@Transactional`.

Call chain:

```
AuthService.verifyTwoFactor(@Transactional)
  -> credentials.publishNewDeviceLoginIfNew(userId, client)      // CredentialServiceImpl
       -> loginHistory.publishNewDeviceLoginIfNew(userId, client) // LoginHistoryService
            -> history.findByUserIdAndDeletedAtIsNull(userId)     // previous rows only
            -> events.publish(topics.usersEvents(), ...)          // outbox, MANDATORY tx
```

## 4. Event contract

- **Event type:** `NEW_DEVICE_LOGIN` (SCREAMING_SNAKE_CASE, matches `EventEnvelope`).
- **Topic:** `users.events` (`KafkaTopicsProperties.usersEvents()`); message key `userId`;
  aggregate type `user`; version `1`; producer `tema-01-users-service`.
- **Known consumer:** Notifications service (`tema-11`).
- **Payload** (no credential material, **no IP** - privacy):

```java
public record NewDeviceLoginPayload(
        String userId, String loginAt, String userAgent, String country, String city) { }
```

The IP stays out on purpose: the security email only needs *which device*, *which
place* and *when*, and the IP is the single most sensitive field of a login.

## 5. Files

| # | File | Change |
|---|---|---|
| 1 | `src/main/.../shared/events/NewDeviceLoginPayload.java` | new record |
| 2 | `src/main/.../users/services/LoginHistoryService.java` | +`AccountEventPublisher`, +`KafkaTopicsProperties`, +`publishNewDeviceLoginIfNew` |
| 3 | `src/main/.../users/services/CredentialService.java` | +interface method |
| 4 | `src/main/.../users/services/impl/CredentialServiceImpl.java` | implement, delegating, best-effort |
| 5 | `src/main/.../auth/services/AuthService.java` | +1 call in `verifyTwoFactor` |
| 6 | `docs/KAFKA-EVENT-CONTRACTS.md` | `### NEW_DEVICE_LOGIN` section |
| 7 | `src/test/.../users/services/LoginHistoryServiceTest.java` | update constructor (2 sites) |
| 8 | `src/test/.../users/services/LoginHistoryServiceReadTest.java` | update constructor (1 site) |
| 9 | `src/test/.../users/services/LoginHistoryServiceNewDeviceTest.java` | new unit test |
| 10 | `src/test/.../users/NewDeviceLoginIT.java` | new integration test |
| - | `tools/author-coverage.ps1` (outside the repos) | personal JaCoCo-per-author helper |

## 6. Implementation

### 6.1 `NewDeviceLoginPayload`

```java
public record NewDeviceLoginPayload(
        String userId, String loginAt, String userAgent, String country, String city) { }
```

Javadoc with one `@param` per component (Checkstyle). No behaviour.

### 6.2 `LoginHistoryService`

New fields `events` (AccountEventPublisher) and `topics` (KafkaTopicsProperties), two
new constructor parameters (documented), and:

```java
public void publishNewDeviceLoginIfNew(UUID userId, ClientContext client) {
    if (client == null || client.ipAddress() == null) {
        return;
    }
    GeoLocation place = geo.locate(client.ipAddress());
    String agent = truncate(client.userAgent());
    List<LoginHistory> previous = history.findByUserIdAndDeletedAtIsNull(userId);
    if (!isNewDevice(previous, agent) && !isNewLocation(previous, place)) {
        return;
    }
    events.publish(topics.usersEvents(), userId.toString(), "NEW_DEVICE_LOGIN", 1,
            "user", userId,
            new NewDeviceLoginPayload(userId.toString(), Instant.now().toString(),
                    agent, place.country(), place.city()));
}

private static boolean isNewDevice(List<LoginHistory> previous, String userAgent) {
    if (userAgent == null) {
        return false;
    }
    return previous.stream().noneMatch(row -> userAgent.equals(row.getUserAgent()));
}

private static boolean isNewLocation(List<LoginHistory> previous, GeoLocation place) {
    if (place.country() == null) {
        return false;
    }
    return previous.stream().noneMatch(row ->
            place.country().equals(row.getCountry()) && Objects.equals(place.city(), row.getCity()));
}
```

`truncate(...)` cuts the agent the same way `LoginHistory.create` does
(`USER_AGENT_MAX_LENGTH`), so a login that stores a cut agent is later compared
against the cut value and does not re-alert forever.

### 6.3 `CredentialService` / `CredentialServiceImpl`

Interface method (Javadoc, HU #4076). Impl delegates and swallows, like
`recordLoginHistory`:

```java
@Override
public void publishNewDeviceLoginIfNew(UUID userId, ClientContext client) {
    try {
        loginHistory.publishNewDeviceLoginIfNew(userId, client);
    } catch (RuntimeException failure) {
        LOG.warn("NEW_DEVICE_LOGIN_NOT_PUBLISHED userId={} cause={}",
                userId, failure.getClass().getSimpleName());
    }
}
```

### 6.4 `AuthService.verifyTwoFactor(challengeId, code, client)`

```java
credentials.recordLogin(userId);
credentials.recordLoginHistory(userId, client);
credentials.publishNewDeviceLoginIfNew(userId, client);
return issueTokenPair(userId);
```

## 7. Tests

### 7.1 Unit - `LoginHistoryServiceNewDeviceTest`

- empty previous history -> publishes `NEW_DEVICE_LOGIN` with the derived place.
- same `User-Agent` + same `(country, city)` -> publishes nothing.
- new `User-Agent`, same place -> publishes.
- new place, same `User-Agent` -> publishes.
- `client == null`, and client with `ipAddress == null` -> publishes nothing.
- `User-Agent == null` -> not a new-device signal (no publish when the place matches).
- unknown place (`country == null`) -> falls back to device only.
- oversized `User-Agent` -> truncated before comparing (a stored cut value matches).

### 7.2 Integration - `NewDeviceLoginIT` (Testcontainers MySQL + Redis, poller off)

- first login -> one `NEW_DEVICE_LOGIN` row, payload fields correct.
- second login, same device and place -> still one.
- login from a new device -> two.
- login from a new place (mocked `GeoLocator`) -> two.
- login without an IP -> zero.

The second/third scenarios **await the async history row** before the next login,
because the row is written off-thread; without the wait the second detection could
still see an empty history and publish again.

## 8. Verification

```bash
# compile
mvn -B test-compile

# unit tests touched
mvn -B test -Dtest=LoginHistoryServiceTest,LoginHistoryServiceReadTest,LoginHistoryServiceNewDeviceTest

# the new integration test (Docker Desktop must be running)
mvn -B verify "-Dit.test=NewDeviceLoginIT" -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false
```

Known caveats: the full `mvn clean verify` fails on a pre-existing `AssetStorageIT`
(Garage RPC, PR #103) unrelated to this task; the focused `verify -Dit.test=...` runs
unit tests + that IT + Checkstyle + PMD.

## 9. Coverage - JaCoCo, personal, no `pom.xml` change

`pom.xml` is Ramiro's file (TASK-ASSIGNMENT: *"Three files belong to Ramiro alone"*),
so JaCoCo is **not** declared in the build. It is run from the command line, and only
Lorenzo's own lines are measured:

```bash
mvn -B org.jacoco:jacoco-maven-plugin:prepare-agent verify \
    org.jacoco:jacoco-maven-plugin:report
# report: target/site/jacoco/index.html + target/site/jacoco/jacoco.xml
```

`tools/author-coverage.ps1` (outside the repos) crosses `git blame` (the lines authored
by a given author) with `jacoco.xml` (covered or not) and prints the author's line
coverage plus the uncovered `file:line` list. It is how "100% of my code" is checked
without adding a shared build gate. If `prepare-agent` fails to instrument the
failsafe (IT) run, the fallback is JaCoCo's offline mode
(`org.jacoco:jacoco-maven-plugin:instrument` before `verify`, `restore-instrumented-classes`
after), which is also pom-free.

## 10. Manual end-to-end - what to bring up

1. `cd tpi-system-compose && cp .env.example .env` (fill secrets) `&& docker login ghcr.io`.
2. The stack runs a **published** `USERS_IMAGE`; build the local code and point `.env` at it:
   ```bash
   cd tpi-users && docker build -t tpi-users:dev .
   # .env: USERS_IMAGE=tpi-users:dev
   ```
3. `cd tpi-system-compose && docker compose up -d` -> nginx, front, MySQL, Redis,
   `event-bus` (Kafka), `kafka-init` (creates `users.events`), `users-service`, gateway.
   Notifications/mailpit are **not** needed: the email is #4190/#4191.
4. Login through the gateway with a fixed `User-Agent`; the 2FA code is read from the
   development inbox (`/dev/`), as usual. Routes: Swagger at
   `http://localhost:3000/api/users/public/docs`.
5. Observe the outbox row:
   `docker compose exec mysql ... SELECT event_type, status FROM outbox_events WHERE event_type='NEW_DEVICE_LOGIN';`
   It moves `PENDING` -> `PUBLISHED` within ~3 s (poller).
6. Consume the message:
   ```bash
   docker compose exec event-bus /opt/kafka/bin/kafka-console-consumer.sh \
     --bootstrap-server localhost:29092 --topic users.events
   ```
7. Repeat the login with the **same** `User-Agent` -> no new event. A login with a
   **different** `User-Agent` -> a second `NEW_DEVICE_LOGIN`. That is the new-device case.

A **new place** cannot be spoofed through nginx (it sets `X-Real-IP` from the real peer),
so that axis is covered by the mocked-`GeoLocator` IT, not by hand.

## 11. Non-goals

- Rendering or sending the email (that is `tpi-notifications`, #4190/#4191).
- Any change to the Kafka contract ownership: the payload is additive, documented in
  `docs/KAFKA-EVENT-CONTRACTS.md`.
- Any change to `pom.xml`, `application.yml` or `Dockerfile`.
