# User Lifecycle Events for Notifications — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Publish `PASSWORD-CHANGED`, `TOUR-COMPLETED` and `PROFILE-COMPLETED` on `user-events` so the Notifications service (tema-11, HU 33 tasks T09/T10/T13) can drop its stubs.

**Architecture:** Each event is written to the transactional outbox (`AccountEventPublisher.publish`) inside the same transaction that commits the state change, exactly like `ACCOUNT-DEACTIVATED`. The `OutboxPoller` delivers it; no new infrastructure. Notifications keeps a local projection fed by these events plus the existing `STUDENT-REGISTERED` and `ACCOUNT-DEACTIVATED` — there is no `GET /api/users/profile/status`.

**Tech Stack:** Java 21, Spring Boot, Spring Kafka, JPA/MySQL, Testcontainers ITs.

**Spec:** Taiga HU 33 "Notificaciones de eventos de usuario" + tasks 1464 (T09), 1465 (T10), 1468 (T13); the agreed answers A1 (password contract) and A2 (event, not REST) below.

## Global Constraints

- Envelope: `EventEnvelope` as-is — `eventId`, `eventType`, `eventVersion`, `timestamp`, `producer` = `tema-01-users`, `payload`.
- Topic: `topics.userEvents()` (`user-events`). Message key: `userId`. `aggregateType` = `"user"`, `aggregateId` = the user id.
- `eventVersion` = `1` for the three new events.
- Payload fields are strings (UUID and ISO-8601 instants as text), matching `AccountDeactivatedPayload`.
- No payload ever carries a password, a hash, a token, or a link.
- Code, comments, test names and commit messages in English. No tooling attribution in commits or PRs.
- `auth/` may reach `users/` only through `CredentialService` / `EphemeralTokenService` (`ArchitectureTest`). Publishing from `auth/` uses `shared/events` and `config`, which is allowed.

## Decisions

- **A1 (done):** `PASSWORD-CHANGED` v1 on `user-events`, payload `{ userId, changedAt, trigger }`, `trigger` ∈ `USER_CHANGE` | `PASSWORD_RESET`.
- **A2 (done):** profile/tour state is published as events; no REST endpoint.
- **D1 (done):** "profile completed" = onboarding finished, i.e. the moment `first_login` goes from `true` to `false` in `GitProviderLinkService.closeOnboardingIfReady` (tour done + GitHub linked when the deployment requires it; tour alone when it does not, DEC-GL-05). It covers both deployments with one rule, and unlinking GitHub never resets `first_login`, so it fires at most once per account.
- **D2 (OPEN — does not block):** window start. Notifications counts 24h/48h from "first login"; we have no first-login timestamp. Proposal: they use the envelope `timestamp` of `STUDENT-REGISTERED`. If they need the real first login, that is a follow-up `FIRST-LOGIN` event, not in this plan.

## Review Focus

1. A password change that fails (wrong current password, policy violation, rolled-back reset) must leave **no** `PASSWORD-CHANGED` in the outbox — Task 1 pins it.
2. Calling `PATCH /me/onboarding` twice must produce **one** `TOUR-COMPLETED`, not two — Task 2 pins it.
3. The `PASSWORD-CHANGED` payload must not contain the new password or its hash — Task 1 pins it by asserting the exact field set.
4. A reset must be labelled `PASSWORD_RESET` and a voluntary change `USER_CHANGE` (Notifications may word them differently) — Task 1 pins both.
5. Unlinking and re-linking GitHub, or confirming the tour again after onboarding closed, must not emit a second `PROFILE-COMPLETED` — Task 3 pins it.

## Prerequisite (separate branch, must merge first)

- **`EventEnvelope` rejects underscores.** `EVENT_TYPE_PATTERN` is `[A-Z0-9]+(?:-[A-Z0-9]+)*`, but every `EmailType` event is `EMAIL_*`, so `EventEnvelope.create` throws for every mail. That is why `AdminRecoveryCommandTest.breakglassEmailsEveryActiveAdmin` is red on `develop`, and it will also break `PasswordResetIT` (it requests a reset mail). The same pattern rejects Courses' `STUDENT_ENROLLED` on read. Fix in `fix/event-type-pattern` (accept `[-_]` as separator, tests for both styles), merge to `develop`, then merge `develop` into this branch before running Task 1's ITs.

## Out of scope (tracked separately)

- **Courses activation integration:** `INTEGRACION-users-course-activacion-alumno.md` (listener retarget to `STUDENT_ENROLLED`, enabling results `ROSTER_MATCH` / `INVITATION_CODE`). Its own branch.

## File Structure

- Create `src/main/java/ar/edu/utn/frc/tup/p4/usersservice/shared/events/PasswordChangedPayload.java` — payload record + `Trigger` enum.
- Create `src/main/java/ar/edu/utn/frc/tup/p4/usersservice/shared/events/TourCompletedPayload.java`
- Create `src/main/java/ar/edu/utn/frc/tup/p4/usersservice/shared/events/ProfileCompletedPayload.java` (Task 3)
- Modify `src/main/java/ar/edu/utn/frc/tup/p4/usersservice/auth/services/PasswordService.java` — publish after both `updatePassword` calls.
- Modify `src/main/java/ar/edu/utn/frc/tup/p4/usersservice/users/services/UserService.java:182-188` — publish on the tour transition.
- Modify `src/main/java/ar/edu/utn/frc/tup/p4/usersservice/users/services/GitProviderLinkService.java:165-173` — publish when onboarding closes (Task 3).
- Modify `docs/KAFKA-EVENT-CONTRACTS.md` — one section per event under "Domain: Users", with `tema-11` as known consumer.
- Tests: `src/test/java/.../auth/PasswordResetIT.java`, new `src/test/java/.../users/TourCompletedEventIT.java`, new `src/test/java/.../users/ProfileCompletedEventIT.java`.

---

### Task 1: PASSWORD-CHANGED

**Files:**
- Create: `src/main/java/ar/edu/utn/frc/tup/p4/usersservice/shared/events/PasswordChangedPayload.java`
- Modify: `src/main/java/ar/edu/utn/frc/tup/p4/usersservice/auth/services/PasswordService.java:44-89,146-168`
- Modify: `docs/KAFKA-EVENT-CONTRACTS.md` (new `### PASSWORD-CHANGED` after `ACCOUNT-DEACTIVATED`)
- Test: `src/test/java/ar/edu/utn/frc/tup/p4/usersservice/auth/PasswordResetIT.java`

**Interfaces:**
- Consumes: `AccountEventPublisher.publish(String topic, String messageKey, String eventType, int eventVersion, String aggregateType, UUID aggregateId, Object payload)`; `KafkaTopicsProperties.userEvents()`; test helpers `findOutboxEvent(UUID, String)`, `countOutboxEvents(UUID, String)`, `outboxPayload(OutboxEvent)` from `AbstractIntegrationTest`.
- Produces: `record PasswordChangedPayload(String userId, String changedAt, String trigger)` with nested `enum Trigger { USER_CHANGE, PASSWORD_RESET }`.

- [ ] **Step 1: Write the failing tests** — append to `PasswordResetIT`:

```java
    @Test
    void voluntaryChangePublishesPasswordChangedWithUserChangeTrigger() {
        User user = createUser("evt1" + SUF);
        passwords.change(user.getId(), "validpassword1", "newvalidpassword1");

        JsonNode payload = outboxPayload(findOutboxEvent(user.getId(), "PASSWORD-CHANGED"));
        assertThat(payload.get("userId").asText()).isEqualTo(user.getId().toString());
        assertThat(payload.get("trigger").asText()).isEqualTo("USER_CHANGE");
        assertThat(Instant.parse(payload.get("changedAt").asText())).isNotNull();
        // Exact field set: nothing credential-shaped can ride along.
        assertThat(payload.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("userId", "changedAt", "trigger");
    }

    @Test
    void confirmedResetPublishesPasswordChangedWithResetTrigger() {
        User user = createUser("evt2" + SUF);
        passwords.requestReset("evt2" + SUF);
        passwords.confirmReset(spy.lastToken(), "newvalidpassword1");

        JsonNode payload = outboxPayload(findOutboxEvent(user.getId(), "PASSWORD-CHANGED"));
        assertThat(payload.get("trigger").asText()).isEqualTo("PASSWORD_RESET");
    }

    @Test
    void failedChangesPublishNoPasswordChanged() {
        User user = createUser("evt3" + SUF);
        assertThatThrownBy(() -> passwords.change(user.getId(), "wrongpassword12", "newvalidpassword1"))
                .isInstanceOf(ApiException.class);
        passwords.requestReset("evt3" + SUF);
        assertThatThrownBy(() -> passwords.confirmReset(spy.lastToken(), "short"))
                .isInstanceOf(ApiException.class);

        assertThat(countOutboxEvents(user.getId(), "PASSWORD-CHANGED")).isZero();
    }
```

Add imports `com.fasterxml.jackson.databind.JsonNode` and `java.time.Instant` if missing.

- [ ] **Step 2: Run to verify they fail**

Run: `mvn verify -Dit.test=PasswordResetIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: the two positive tests FAIL with `No PASSWORD-CHANGED event was written to the outbox`; `failedChangesPublishNoPasswordChanged` passes already (it guards the implementation).

- [ ] **Step 3: Create the payload**

```java
package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

/**
 * Payload of {@code PASSWORD-CHANGED}. Carries no credential material:
 * consumers only learn that, when and how the password changed.
 *
 * @param userId    the account whose password changed
 * @param changedAt when the change was committed, ISO-8601
 * @param trigger   the flow that changed it, see {@link Trigger}
 */
public record PasswordChangedPayload(String userId, String changedAt, String trigger) {

    /** The flow that produced the change. */
    public enum Trigger {
        /** The authenticated user changed it, proving the current password. */
        USER_CHANGE,
        /** The user set it through a password-reset link. */
        PASSWORD_RESET
    }
}
```

- [ ] **Step 4: Publish from `PasswordService`**

Add fields and constructor parameters (keep the existing one-line-assignment style):

```java
    /** Writes domain events to the transactional outbox. */
    private final AccountEventPublisher events;
    /** Kafka topic names. */
    private final KafkaTopicsProperties topics;
```

Constructor gains `AccountEventPublisher accountEventPublisher, KafkaTopicsProperties kafkaTopicsProperties` (with `@param` lines) and assigns `this.events = accountEventPublisher; this.topics = kafkaTopicsProperties;`.

In `change(...)`, after `credentials.updatePassword(userId, newPassword);`:

```java
        publishPasswordChanged(userId, PasswordChangedPayload.Trigger.USER_CHANGE);
```

In `confirmReset(...)`, after `credentials.updatePassword(userId, newPassword);`:

```java
        publishPasswordChanged(userId, PasswordChangedPayload.Trigger.PASSWORD_RESET);
```

New private method:

```java
    // Written in the same transaction as the new hash: a change that rolls
    // back leaves no event, so Notifications never confirms a change that
    // did not happen.
    private void publishPasswordChanged(UUID userId, PasswordChangedPayload.Trigger trigger) {
        events.publish(topics.userEvents(), userId.toString(), "PASSWORD-CHANGED", 1,
                "user", userId,
                new PasswordChangedPayload(userId.toString(), Instant.now().toString(), trigger.name()));
    }
```

Imports: `...config.KafkaTopicsProperties`, `...shared.events.AccountEventPublisher`, `...shared.events.PasswordChangedPayload`, `java.time.Instant`.

If a unit test constructs `PasswordService` directly (`grep -rn "new PasswordService(" src/test`), add the two new arguments there.

- [ ] **Step 5: Run to verify they pass**

Run: `mvn verify -Dit.test=PasswordResetIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS (all tests in the class).

- [ ] **Step 6: Document the contract** — add to `docs/KAFKA-EVENT-CONTRACTS.md` under "Domain: Users", same shape as `STUDENT-REGISTERED`:

````markdown
### PASSWORD-CHANGED

- Description: published when a password change is committed, either by the
  authenticated user or through a password-reset link. Never published for a
  change that fails or rolls back.
- Event Type: `PASSWORD-CHANGED`
- Event Version: `1`
- Producer: `tema-01-users`
- Known consumer: Notifications service (`tema-11`)
- Payload fields:
  - `userId`: string UUID, required. The account whose password changed.
  - `changedAt`: string ISO-8601 instant, required. When the change was
    committed.
  - `trigger`: string, required. `USER_CHANGE` or `PASSWORD_RESET`.
- The payload never carries the password, its hash, or any link.

Example:

```json
{
  "eventId": "0b8f5c3e-6a3d-4a4e-9f0e-2d1c7b9a8e11",
  "eventType": "PASSWORD-CHANGED",
  "eventVersion": 1,
  "timestamp": "2026-09-27T14:05:10.123Z",
  "producer": "tema-01-users",
  "payload": {
    "userId": "5d1e09d8-98e2-4ee7-b763-3cbf096a503a",
    "changedAt": "2026-09-27T14:05:10.101Z",
    "trigger": "USER_CHANGE"
  }
}
```
````

- [ ] **Step 7: Commit**

```bash
git add src/main/java/ar/edu/utn/frc/tup/p4/usersservice/shared/events/PasswordChangedPayload.java \
        src/main/java/ar/edu/utn/frc/tup/p4/usersservice/auth/services/PasswordService.java \
        src/test/java/ar/edu/utn/frc/tup/p4/usersservice/auth/PasswordResetIT.java \
        docs/KAFKA-EVENT-CONTRACTS.md
git commit -m "feat(events): publish PASSWORD-CHANGED on user-events"
```

---

### Task 2: TOUR-COMPLETED

**Files:**
- Create: `src/main/java/ar/edu/utn/frc/tup/p4/usersservice/shared/events/TourCompletedPayload.java`
- Modify: `src/main/java/ar/edu/utn/frc/tup/p4/usersservice/users/services/UserService.java:182-188`
- Modify: `docs/KAFKA-EVENT-CONTRACTS.md`
- Test (create): `src/test/java/ar/edu/utn/frc/tup/p4/usersservice/users/TourCompletedEventIT.java`

**Interfaces:**
- Consumes: `UserService.completeOnboarding(UUID, boolean)`, `User.isGuidedTourCompleted()`, the `events` / `topics` fields `UserService` already has.
- Produces: `record TourCompletedPayload(String userId, String completedAt)`.

- [ ] **Step 1: Write the failing test**

```java
package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserService;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TourCompletedEventIT extends AbstractIntegrationTest {

    @Autowired UserService users;
    @Autowired UserRepository repo;

    private User newStudent() {
        User u = User.create("Ana", "P", "tour-evt-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        return repo.saveAndFlush(u);
    }

    @Test
    void completingTheTourPublishesTourCompleted() {
        User u = newStudent();
        users.completeOnboarding(u.getId(), true);

        JsonNode payload = outboxPayload(findOutboxEvent(u.getId(), "TOUR-COMPLETED"));
        assertThat(payload.get("userId").asText()).isEqualTo(u.getId().toString());
        assertThat(Instant.parse(payload.get("completedAt").asText())).isNotNull();
    }

    @Test
    void completingTheTourTwicePublishesOnlyOnce() {
        User u = newStudent();
        users.completeOnboarding(u.getId(), true);
        users.completeOnboarding(u.getId(), true);

        assertThat(countOutboxEvents(u.getId(), "TOUR-COMPLETED")).isEqualTo(1);
    }
}
```

Check the real package of `Role`, `AccountStatus` and `UserRepository` against `OnboardingGitHubDisabledIT` imports before running.

- [ ] **Step 2: Run to verify it fails**

Run: `mvn verify -Dit.test=TourCompletedEventIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: both FAIL (`No TOUR-COMPLETED event...` / count 0 ≠ 1).

- [ ] **Step 3: Create the payload**

```java
package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

/**
 * Payload of {@code TOUR-COMPLETED}.
 *
 * @param userId      the account that finished the guided tour
 * @param completedAt when it was recorded, ISO-8601
 */
public record TourCompletedPayload(String userId, String completedAt) {
}
```

- [ ] **Step 4: Publish on the transition only**

Replace `completeOnboarding` in `UserService`:

```java
    @Transactional
    public void completeOnboarding(UUID id, boolean tourOk) {
        User u = find(id);
        // Only the false -> true transition is news: the endpoint may be
        // called again and Notifications must not see the tour finish twice.
        boolean alreadyCompleted = u.isGuidedTourCompleted();
        u.completeOnboarding(tourOk);
        gitLinks.closeOnboardingIfReady(u);
        repo.save(u);
        if (!alreadyCompleted) {
            events.publish(topics.userEvents(), id.toString(), "TOUR-COMPLETED", 1,
                    "user", id, new TourCompletedPayload(id.toString(), Instant.now().toString()));
        }
    }
```

Import `...shared.events.TourCompletedPayload` (and `java.time.Instant` if missing).

- [ ] **Step 5: Run to verify it passes, plus the onboarding suites**

Run: `mvn verify -Dit.test='TourCompletedEventIT,Onboarding*IT' -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS.

- [ ] **Step 6: Document the contract** — `### TOUR-COMPLETED` under "Domain: Users": description "published the first time an account records the guided tour as completed; repeated confirmations publish nothing"; version `1`; known consumer Notifications (`tema-11`); fields `userId` (string UUID, required), `completedAt` (ISO-8601, required); note "published for every role — consumers interested in students correlate with `STUDENT-REGISTERED`"; JSON example in the same shape as Task 1.

- [ ] **Step 7: Commit**

```bash
git add src/main/java/ar/edu/utn/frc/tup/p4/usersservice/shared/events/TourCompletedPayload.java \
        src/main/java/ar/edu/utn/frc/tup/p4/usersservice/users/services/UserService.java \
        src/test/java/ar/edu/utn/frc/tup/p4/usersservice/users/TourCompletedEventIT.java \
        docs/KAFKA-EVENT-CONTRACTS.md
git commit -m "feat(events): publish TOUR-COMPLETED on user-events"
```

---

### Task 3: PROFILE-COMPLETED

**Files:**
- Create: `src/main/java/ar/edu/utn/frc/tup/p4/usersservice/shared/events/ProfileCompletedPayload.java`
- Modify: `src/main/java/ar/edu/utn/frc/tup/p4/usersservice/users/services/GitProviderLinkService.java` (fields, constructor, `closeOnboardingIfReady` at 165-173)
- Modify: `src/test/java/ar/edu/utn/frc/tup/p4/usersservice/users/services/GitProviderLinkServiceTest.java:58-67` (constructor gains two arguments)
- Modify: `docs/KAFKA-EVENT-CONTRACTS.md`
- Test: `src/test/java/ar/edu/utn/frc/tup/p4/usersservice/users/OnboardingWithGitLinkIT.java`, `src/test/java/ar/edu/utn/frc/tup/p4/usersservice/users/OnboardingGitHubDisabledIT.java`

**Interfaces:**
- Consumes: `GitProviderLinkService.closeOnboardingIfReady(User)` (package-private, called from `UserService.completeOnboarding` and `GitProviderLinkService.link`, both `@Transactional`); `User.isFirstLogin()`; `AccountEventPublisher`; `KafkaTopicsProperties`.
- Produces: `record ProfileCompletedPayload(String userId, String completedAt)`.

- [ ] **Step 1: Write the failing tests**

Append to `OnboardingWithGitLinkIT` (GitHub required):

```java
    @Test
    void closing_onboarding_publishes_profile_completed_once() {
        User u = activeUser();
        users.completeOnboarding(u.getId(), true);
        assertThat(countOutboxEvents(u.getId(), "PROFILE-COMPLETED")).isZero();   // tour alone is not enough

        gitLinks.link(u.getId(), GitProvider.GITHUB, new GitProviderIdentity("ext-" + UUID.randomUUID(), "octocat"));
        JsonNode payload = outboxPayload(findOutboxEvent(u.getId(), "PROFILE-COMPLETED"));
        assertThat(payload.get("userId").asText()).isEqualTo(u.getId().toString());
        assertThat(Instant.parse(payload.get("completedAt").asText())).isNotNull();

        // Neither a re-link nor a repeated tour confirmation reopens onboarding.
        gitLinks.unlink(u.getId(), GitProvider.GITHUB);
        gitLinks.link(u.getId(), GitProvider.GITHUB, new GitProviderIdentity("ext-" + UUID.randomUUID(), "octocat"));
        users.completeOnboarding(u.getId(), true);
        assertThat(countOutboxEvents(u.getId(), "PROFILE-COMPLETED")).isEqualTo(1);
    }
```

Append to `OnboardingGitHubDisabledIT` (GitHub not required):

```java
    @Test
    void tour_alone_publishes_profile_completed_when_github_disabled() {
        User u = User.create("Ana", "P", "onb-off-evt-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", Role.STUDENT, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(u);

        users.completeOnboarding(u.getId(), true);

        assertThat(countOutboxEvents(u.getId(), "PROFILE-COMPLETED")).isEqualTo(1);
    }
```

Add imports `com.fasterxml.jackson.databind.JsonNode` and `java.time.Instant` where missing.

- [ ] **Step 2: Run to verify they fail**

Run: `mvn verify -Dit.test='OnboardingWithGitLinkIT,OnboardingGitHubDisabledIT' -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: the two new tests FAIL (`No PROFILE-COMPLETED event...` / count 0 ≠ 1); the existing ones still pass.

- [ ] **Step 3: Create the payload**

```java
package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

/**
 * Payload of {@code PROFILE-COMPLETED}: the account finished onboarding.
 *
 * @param userId      the account whose onboarding closed
 * @param completedAt when it closed, ISO-8601
 */
public record ProfileCompletedPayload(String userId, String completedAt) {
}
```

- [ ] **Step 4: Publish where `first_login` is cleared**

In `GitProviderLinkService` add fields:

```java
    /** Writes domain events to the transactional outbox. */
    private final AccountEventPublisher events;
    /** Kafka topic names. */
    private final KafkaTopicsProperties topics;
```

Constructor gains `AccountEventPublisher accountEventPublisher, KafkaTopicsProperties kafkaTopicsProperties` after `registry` (before the `@Value` flag), with `@param` lines, and assigns both.

Replace `closeOnboardingIfReady`:

```java
    void closeOnboardingIfReady(User user) {
        // Already closed: unlink never reopens onboarding (DEC-GL-14), so a
        // re-link or a repeated tour confirmation is not news.
        if (!user.isFirstLogin() || !user.isGuidedTourCompleted()) {
            return;
        }
        if (githubLinkRequired && !hasActiveGitHubLink(user.getId())) {
            return;
        }
        user.clearFirstLogin();
        events.publish(topics.userEvents(), user.getId().toString(), "PROFILE-COMPLETED", 1,
                "user", user.getId(),
                new ProfileCompletedPayload(user.getId().toString(), Instant.now().toString()));
    }
```

Imports: `...config.KafkaTopicsProperties`, `...shared.events.AccountEventPublisher`, `...shared.events.ProfileCompletedPayload`, `java.time.Instant`. Confirm `User.isFirstLogin()` exists (`grep -n "isFirstLogin" src/main/java/ar/edu/utn/frc/tup/p4/usersservice/users/entities/User.java`).

In `GitProviderLinkServiceTest`, add `@Mock AccountEventPublisher events;` and pass `events, new KafkaTopicsProperties("user-events", "mail.events", "identity.audit.events", "courses.events")` in both factory methods (lines 58-67), in the new parameter position.

- [ ] **Step 5: Run to verify they pass, plus every onboarding and git-link suite**

Run: `mvn test -Dtest=GitProviderLinkServiceTest && mvn verify -Dit.test='Onboarding*IT,GitProvider*IT,LegacyGithubHandleIT' -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS.

- [ ] **Step 6: Document the contract** — `### PROFILE-COMPLETED` under "Domain: Users": description "published once per account, when onboarding closes: guided tour completed and, when the deployment requires it, GitHub linked. With GitHub linking not required, the tour alone closes it. Unlinking GitHub does not reopen onboarding"; version `1`; known consumer Notifications (`tema-11`); fields `userId` (string UUID, required), `completedAt` (ISO-8601, required); note "`TOUR-COMPLETED` always precedes it for the same account"; JSON example in the same shape as Task 1.

- [ ] **Step 7: Commit**

```bash
git add src/main/java/ar/edu/utn/frc/tup/p4/usersservice/shared/events/ProfileCompletedPayload.java \
        src/main/java/ar/edu/utn/frc/tup/p4/usersservice/users/services/GitProviderLinkService.java \
        src/test/java/ar/edu/utn/frc/tup/p4/usersservice/users/services/GitProviderLinkServiceTest.java \
        src/test/java/ar/edu/utn/frc/tup/p4/usersservice/users/OnboardingWithGitLinkIT.java \
        src/test/java/ar/edu/utn/frc/tup/p4/usersservice/users/OnboardingGitHubDisabledIT.java \
        docs/KAFKA-EVENT-CONTRACTS.md
git commit -m "feat(events): publish PROFILE-COMPLETED when onboarding closes"
```

---

### Task 4: Full verification and PR

- [ ] **Step 1:** `mvn verify` — everything green. Requires `fix/event-type-pattern` merged in (see Prerequisite); without it the mail-sending suites fail for a reason unrelated to this branch.
- [ ] **Step 2:** Run the static analysis the CI runs (see `.github/workflows/verify.yml`) and fix new PMD/Checkstyle findings in touched files.
- [ ] **Step 3:** Push `feature/user-lifecycle-events`, open the PR against `develop`. Description in English, no attribution lines. It includes the three contracts, the D1/D2 notes, and the out-of-scope items.
- [ ] **Step 4:** Send Notifications the final contract section (answers A1/A2) so T09/T10/T13 can be unblocked.
