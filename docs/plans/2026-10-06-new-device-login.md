# NEW_DEVICE_LOGIN - login from a new device or place

> Taiga task **#4189** (6 h, `tpi-users`) - HU **#4076** *Notificaciones de seguridad por email* - Epic **#13** (Kafka).
> **Producer side only.** The email is rendered by the notifications service, which is
> tasks **#4190** and **#4191** in `tpi-notifications`. Kafka is the boundary between
> the two repos; this plan stops at the outbox row.

## 1. Goal

Right after a login completes its second factor and commits, detect whether the user
(who already has prior login history) is logging in from a device or a place never
seen for that account, and - if so - enqueue a `NEW_DEVICE_LOGIN` event in the
transactional outbox for the poller to publish to Kafka, before persisting the new
`login_history` row.

The login must never be blocked or rolled back by this: both the outbox write and the
history insert run synchronously on the calling thread in `afterCommit` inside isolated
`REQUIRES_NEW` transactions, and any failure is swallowed and logged (best-effort).
Conversely, if `verifyTwoFactor` (or `issueTokenPair`) fails and rolls back, `afterCommit`
never runs, so neither a history row nor an outbox event is written.

## 2. Decision - what counts as "new"

A login **publishes** when the account already has at least one active `login_history`
row (`hasHistory`) **and** either the device is new **or** the place is new:

- **device** = `(browserFamily, osFamily)` normalized from the `User-Agent` header via
  `UserAgentNormalizer` (falling back to exact `user_agent` match when `browser_family`
  is `NULL` on legacy rows from HU #4068).
- **place** = `(country, city)` derived from the client IP through `GeoLocator`.
- `isNewDevice` = `hasHistory && agent != null && !history.existsByUserIdAndDevice(...)`.
- `isNewLocation` = `hasHistory && country != null && !history.existsByUserIdAndPlace(...)`.
- **publish if `isNewDevice || isNewLocation`.**

Guards that prevent false positives:

- **First login (`!hasHistory`)**: publishes nothing, avoiding a false alert on account
  creation or initial post-deploy login.
- **No usable IP (`client == null || client.ipAddress() == null`)**: ignored completely.
- **Unknown place (`place == null || place.country() == null`)**: `country` and `city`
  remain `null` (never `"Unknown"`), and `isNewLocation` is `false`. Detection falls
  back to the device alone.
- **Missing `User-Agent` (`agent == null`)**: not treated as a new-device signal.

## 3. Architecture & Transaction Boundary

- **`auth/` only reaches `users/` through `CredentialService`** (`ArchitectureTest`).
- **`TransactionSynchronization.afterCommit` + `REQUIRES_NEW` (`TransactionTemplate`)**:
  - `JpaTransactionManager` with `HibernateJpaDialect` does not support JDBC savepoints
    (`Propagation.NESTED`).
  - Scheduling the evaluation and history write in `afterCommit()` guarantees that if
    `issueTokenPair` (e.g. Redis session write) or the login commit fails, nothing is
    written to `login_history` or `outbox_events`.
  - Running `publishIfNew` and `history.save` in separate `REQUIRES_NEW` transactions
    synchronously on the request thread inside `afterCommit()` ensures that:
    1. A failure in `AccountEventPublisher.publish` / `OutboxRepository.save` rolls back
       only the outbox transaction while still recording the `LoginHistory` row and
       returning the issued tokens.
    2. Evaluating `publishIfNew` before `history.save` guarantees the current login row
       is not yet present when `exists...` runs, and executing both synchronously on the
       calling thread eliminates async race conditions between consecutive logins.

## 4. Event contract

- **Event type:** `NEW_DEVICE_LOGIN`
- **Topic:** `users.events` (`KafkaTopicsProperties.usersEvents()`); message key `userId`;
  aggregate type `user`; version `1`; producer `tema-01-users-service`.
- **Known consumer:** Notifications service (`tema-11`).
- **Payload** (no credential material, **no IP**):

```java
public record NewDeviceLoginPayload(
        String userId, String loginAt, String userAgent, String country, String city) { }
```

## 5. Files

| # | File | Change |
|---|---|---|
| 1 | `src/main/.../shared/events/NewDeviceLoginPayload.java` | record for event payload |
| 2 | `src/main/.../users/services/UserAgentNormalizer.java` | browser & OS family normalizer |
| 3 | `src/main/.../users/entities/LoginHistory.java` | `browserFamily` and `osFamily` columns + 6-arg overload |
| 4 | `src/main/.../users/repositories/LoginHistoryRepository.java` | `existsByUserIdAndDeletedAtIsNull`, `existsByUserIdAndDevice`, `existsByUserIdAndPlace` |
| 5 | `src/main/.../users/services/LoginHistoryService.java` | `recordAndPublishIfNew` (`afterCommit` + `REQUIRES_NEW`) |
| 6 | `src/main/.../users/services/CredentialService.java` | `recordLoginHistoryAndPublish` |
| 7 | `src/main/.../users/services/impl/CredentialServiceImpl.java` | delegate best-effort |
| 8 | `src/main/.../auth/services/AuthService.java` | call `recordLoginHistoryAndPublish` in `verifyTwoFactor` |
| 9 | `src/main/resources/db/migration/V94__login_history_families.sql` | nullable family columns + composite indexes |
| 10 | `docs/KAFKA-EVENT-CONTRACTS.md` | `### NEW_DEVICE_LOGIN` section |
| 11 | `src/test/.../users/services/UserAgentNormalizerTest.java` | unit tests for normalizer |
| 12 | `src/test/.../users/services/LoginHistoryServiceNewDeviceTest.java` | unit tests for decision rules |
| 13 | `src/test/.../users/NewDeviceLoginIT.java` | integration tests (including atomicity, legacy rows, unknown place) |
| 14 | `src/test/.../auth/LoginIT.java` | integration test for outbox publish failure isolation |
