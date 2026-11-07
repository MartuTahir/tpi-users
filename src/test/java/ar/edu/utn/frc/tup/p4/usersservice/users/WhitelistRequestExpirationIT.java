package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.support.FakeBackoffice;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.config.WhitelistRequestProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.locks.WhitelistRequestExpirationLock;
import ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history.WhitelistRequestAuditRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.DueRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.WhitelistRequestRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistRequestExpirationService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistRequestExpirationJob;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.invocation.InvocationOnMock;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZoneId;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

/** Acceptance and races against real MySQL, including the HTTP Problem Details contract. */
@Import({WhitelistRequestExpirationIT.TimeConfiguration.class, FakeBackoffice.Config.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "users.whitelist.requests.expiration-ttl=PT2H")
class WhitelistRequestExpirationIT extends AbstractIntegrationTest {

    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

    @TestConfiguration
    static class TimeConfiguration {
        @Bean
        @Primary
        TestClock whitelistTestClock() {
            return new TestClock(new AtomicReference<>(NOW), ZoneOffset.UTC);
        }
    }

    /** Shared test time can advance while a transaction deliberately holds a row lock. */
    static class TestClock extends Clock {
        private final AtomicReference<Instant> time;
        private final ZoneId zone;

        TestClock(AtomicReference<Instant> time, ZoneId zone) {
            this.time = time;
            this.zone = zone;
        }

        void set(Instant instant) { time.set(instant); }

        @Override
        public ZoneId getZone() { return zone; }

        @Override
        public Clock withZone(ZoneId requestedZone) { return new TestClock(time, requestedZone); }

        @Override
        public Instant instant() { return time.get(); }
    }

    @Autowired WhitelistService whitelist;
    @Autowired WhitelistRequestExpirationService expiration;
    @Autowired WhitelistRequestExpirationLock expirationLock;
    @MockitoSpyBean WhitelistRequestRepository requests;
    @Autowired WhitelistRequestAuditRepository history;
    @Autowired EmailWhitelistRepository entries;
    @Autowired FactoryPackSeeder packSeeder;
    @Autowired InitialPackAssignment initialPacks;
    @Autowired UserRepository users;
    @Autowired TransactionTemplate transactions;
    @Autowired TestClock clock;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @LocalServerPort int port;

    @BeforeEach
    void resetTime() { clock.set(NOW); }

    @AfterEach
    void restoreTime() { clock.set(NOW); }

    private UUID actor(Role role) {
        User user = User.createForOrganization(TUP_ID, "Expiration", "Test", uniqueEmail(),
                "$2a$12$h", role, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.clearFirstLogin();
        UUID id = users.saveAndFlush(user).getId();
        packSeeder.seed();
        initialPacks.forRole(id, role);
        return id;
    }

    private String uniqueEmail() {
        return "expiration-" + UUID.randomUUID() + "@frc.utn.edu.ar";
    }

    private WhitelistRequest pending(String email, Instant deadline) {
        return requests.saveAndFlush(WhitelistRequest.createForOrganization(TUP_ID, email,
                actor(Role.PROFESSOR), "Reason", deadline.minus(Duration.ofDays(7)), deadline));
    }

    private RequestStatus status(UUID id) {
        return requests.findById(id).orElseThrow().getStatus();
    }

    @Test
    void creationPersistsTheNonDefaultConfiguredDeadlineAndListsIt() {
        UUID professor = actor(Role.PROFESSOR);
        UUID id = whitelist.request(professor, uniqueEmail(), "Reason");
        assertThat(requests.findById(id).orElseThrow().getExpiresAt()).isEqualTo(NOW.plus(Duration.ofHours(2)));
        assertThat(whitelist.listRequests(actor(Role.ADMIN))).filteredOn(row -> row.id().equals(id.toString()))
                .singleElement().satisfies(row -> assertThat(row.expiresAt()).isEqualTo(NOW.plus(Duration.ofHours(2))));
    }

    @Test
    void dueAndExactlyAtDeadlineExpireWithOneHistorySnapshotAndNoOutboxEvent() {
        WhitelistRequest overdue = pending(uniqueEmail(), NOW.minusSeconds(1));
        WhitelistRequest exact = pending(uniqueEmail(), NOW);
        long outboxBefore = totalOutboxEvents();
        assertThat(expiration.expire(overdue.getId(), NOW)).isTrue();
        assertThat(expiration.expire(exact.getId(), NOW)).isTrue();
        assertThat(expiration.expire(exact.getId(), NOW)).isFalse();
        assertThat(status(overdue.getId())).isEqualTo(RequestStatus.EXPIRED);
        assertThat(status(exact.getId())).isEqualTo(RequestStatus.EXPIRED);
        assertThat(history.findByEntityIdOrderByVersionAsc(exact.getId())).singleElement().satisfies(snapshot -> {
            assertThat(snapshot.getStatus()).isEqualTo(RequestStatus.PENDING);
            assertThat(snapshot.getExpiresAt()).isEqualTo(NOW);
            assertThat(snapshot.getLockVersion()).isZero();
        });
        assertThat(requests.findById(exact.getId()).orElseThrow().getLockVersion()).isEqualTo(1);
        assertThat(totalOutboxEvents()).isEqualTo(outboxBefore);
    }

    @Test
    void futurePendingRemainsPending() {
        WhitelistRequest request = pending(uniqueEmail(), NOW.plusSeconds(1));
        assertThat(expiration.expire(request.getId(), NOW)).isFalse();
        assertThat(status(request.getId())).isEqualTo(RequestStatus.PENDING);
        assertThat(history.findByEntityIdOrderByVersionAsc(request.getId())).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = RequestStatus.class, names = {"APPROVED", "REJECTED"})
    void resolvedStatesRemainUnchanged(RequestStatus resolved) {
        WhitelistRequest request = pending(uniqueEmail(), NOW.plusSeconds(60));
        whitelist.resolve(actor(Role.ADMIN), request.getId(), resolved == RequestStatus.APPROVED, "Reason");
        int snapshots = history.findByEntityIdOrderByVersionAsc(request.getId()).size();
        assertThat(expiration.expire(request.getId(), NOW.plusSeconds(120))).isFalse();
        assertThat(status(request.getId())).isEqualTo(resolved);
        assertThat(history.findByEntityIdOrderByVersionAsc(request.getId())).hasSize(snapshots);
    }

    @ParameterizedTest
    @CsvSource({"ADMIN,true", "ADMIN,false", "GESTOR,true", "GESTOR,false"})
    void expiredReviewIsControlledAndHasNoSideEffects(Role role, boolean approve) {
        WhitelistRequest request = pending(uniqueEmail(), NOW);
        expiration.expire(request.getId(), NOW);
        UUID reviewer = actor(role);
        long outboxBefore = totalOutboxEvents();
        assertThatThrownBy(() -> whitelist.resolve(reviewer, request.getId(), approve, "Reason"))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.getType()).isEqualTo(ErrorTypes.WHITELIST_REQUEST_EXPIRED);
                    assertThat(error.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(error.getMessage()).contains("expired", "cannot be approved or rejected");
                });
        assertThat(entries.existsByOrganizationIdAndEmailAndDeletedAtIsNull(TUP_ID, request.getRequestedEmail()))
                .isFalse();
        assertThat(totalOutboxEvents()).isEqualTo(outboxBefore);
        assertThat(history.findByEntityIdOrderByVersionAsc(request.getId())).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({"ADMIN,true", "ADMIN,false", "GESTOR,true", "GESTOR,false"})
    void deadlineBlocksReviewBeforeTheSchedulerRuns(Role role, boolean approve) throws Exception {
        WhitelistRequest request = pending(uniqueEmail(), NOW);
        UUID reviewer = actor(role);
        long outboxBefore = totalOutboxEvents();
        HttpResponse<String> response = patch(reviewer, role, request.getId(), approve);
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).contains("application/problem+json");
        assertThat(response.body()).contains("https://tpi.utn.frc/errors/whitelist-request-expired",
                "expired", "cannot be approved or rejected");
        assertThat(status(request.getId())).isEqualTo(RequestStatus.PENDING);
        assertThat(entries.existsByOrganizationIdAndEmailAndDeletedAtIsNull(TUP_ID, request.getRequestedEmail()))
                .isFalse();
        assertThat(totalOutboxEvents()).isEqualTo(outboxBefore);
        assertThat(history.findByEntityIdOrderByVersionAsc(request.getId())).isEmpty();
    }

    private HttpResponse<String> patch(UUID reviewer, Role role, UUID requestId, boolean approve) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                        "http://localhost:" + port + "/api/users/whitelist/requests/" + requestId))
                .timeout(TIMEOUT).header("Content-Type", "application/json")
                .header("X-Principal-Type", "user").header("X-User-Id", reviewer.toString())
                .header("X-Organization-Id", TUP_ID.toString())
                .header("X-User-Roles", role.name())
                .method("PATCH", HttpRequest.BodyPublishers.ofString(
                        "{\"approve\":" + approve + ",\"rejection_reason\":\"Reason\"}"))
                .build();
        return CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void expiredRequestAllowsANewPendingRequestAndRetainsTheOldRow() {
        WhitelistRequest previous = pending(uniqueEmail(), NOW);
        expiration.expire(previous.getId(), NOW);
        UUID replacement = whitelist.request(previous.getRequestedBy(), previous.getRequestedEmail(), "Retry");
        assertThat(replacement).isNotEqualTo(previous.getId());
        assertThat(status(previous.getId())).isEqualTo(RequestStatus.EXPIRED);
        assertThat(status(replacement)).isEqualTo(RequestStatus.PENDING);
        assertOnePending(previous.getRequestedEmail());
    }

    @Test
    void renewalExpiresAndFlushesAnOverduePendingRowBeforeInserting() {
        WhitelistRequest previous = pending(uniqueEmail(), NOW);
        UUID replacement = whitelist.request(previous.getRequestedBy(),
                previous.getRequestedEmail().toUpperCase(java.util.Locale.ROOT), "Retry");
        assertThat(status(previous.getId())).isEqualTo(RequestStatus.EXPIRED);
        assertThat(status(replacement)).isEqualTo(RequestStatus.PENDING);
        assertThat(history.findByEntityIdOrderByVersionAsc(previous.getId())).singleElement()
                .satisfies(snapshot -> assertThat(snapshot.getStatus()).isEqualTo(RequestStatus.PENDING));
        assertOnePending(previous.getRequestedEmail());
    }

    @Test
    void activePendingStillRejectsDuplicateCreation() {
        WhitelistRequest previous = pending(uniqueEmail(), NOW.plusSeconds(1));
        assertThatThrownBy(() -> whitelist.request(previous.getRequestedBy(), previous.getRequestedEmail(), "Duplicate"))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.getType()).isEqualTo(ErrorTypes.DUPLICATE_EMAIL);
                    assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                });
        assertOnePending(previous.getRequestedEmail());
    }

    @Test
    void twoConcurrentRenewalsCreateExactlyOneNewPendingRequest() throws Exception {
        WhitelistRequest previous = pending(uniqueEmail(), NOW);
        CountDownLatch bothObservedOldRequest = new CountDownLatch(2);
        doAnswer(invocation -> {
            Object identifier = proceedRepository(invocation);
            if (bothObservedOldRequest.getCount() > 0) {
                assertThat(identifier).isEqualTo(Optional.of(previous.getId().toString()));
                bothObservedOldRequest.countDown();
                await(bothObservedOldRequest); // Neither HTTP request can compete for the row lock before both reads.
            }
            return identifier;
        }).when(requests).findPendingIdByEmail(TUP_ID.toString(), previous.getRequestedEmail());
        Callable<HttpResponse<String>> renew = () -> post(previous.getRequestedBy(), previous.getRequestedEmail());
        List<HttpResponse<String>> outcomes = race(renew, renew);
        assertThat(outcomes).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(200, 409);
        HttpResponse<String> winner = outcomes.stream().filter(response -> response.statusCode() == 200).findFirst().orElseThrow();
        UUID replacement = UUID.fromString(json.readTree(winner.body()).get("id").asText());
        assertThat(replacement).isNotEqualTo(previous.getId());
        assertThat(status(replacement)).isEqualTo(RequestStatus.PENDING);
        HttpResponse<String> loser = outcomes.stream().filter(response -> response.statusCode() == 409).findFirst().orElseThrow();
        assertThat(loser.headers().firstValue("Content-Type").orElseThrow()).contains("application/problem+json");
        assertThat(json.readTree(loser.body()).get("type").asText()).isEqualTo(ErrorTypes.DUPLICATE_EMAIL.toString());
        assertThat(status(previous.getId())).isEqualTo(RequestStatus.EXPIRED);
        assertOnePending(previous.getRequestedEmail());
        assertThat(history.findByEntityIdOrderByVersionAsc(previous.getId())).hasSize(1);
    }

    private HttpResponse<String> post(UUID requester, String email) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/users/whitelist/requests"))
                .timeout(TIMEOUT).header("Content-Type", "application/json")
                .header("X-Principal-Type", "user").header("X-User-Id", requester.toString())
                .header("X-Organization-Id", TUP_ID.toString())
                .header("X-User-Roles", Role.PROFESSOR.name())
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(java.util.Map.of("email", email, "reason", "Retry"))))
                .build();
        return CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void multipleWorkersExpireTheSameRowOnlyOnce() throws Exception {
        WhitelistRequest request = pending(uniqueEmail(), NOW);
        Callable<Boolean> expire = () -> expiration.expire(request.getId(), NOW);
        assertThat(race(expire, expire)).containsExactlyInAnyOrder(true, false);
        assertThat(history.findByEntityIdOrderByVersionAsc(request.getId())).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    void schedulerRacingReviewCannotResolveAnOverdueRequest(boolean approve) throws Exception {
        WhitelistRequest request = pending(uniqueEmail(), NOW);
        UUID reviewer = actor(Role.ADMIN);
        Callable<Object> review = () -> {
            try {
                whitelist.resolve(reviewer, request.getId(), approve, "Reason");
                return "resolved";
            } catch (ApiException failure) {
                return failure.getType();
            }
        };
        List<Object> outcomes = race(() -> expiration.expire(request.getId(), NOW), review);
        assertThat(outcomes).contains(ErrorTypes.WHITELIST_REQUEST_EXPIRED).doesNotContain("resolved");
        expiration.expire(request.getId(), NOW); // A skipped review lock is caught on the next cycle.
        assertThat(status(request.getId())).isEqualTo(RequestStatus.EXPIRED);
        assertThat(entries.existsByOrganizationIdAndEmailAndDeletedAtIsNull(TUP_ID, request.getRequestedEmail()))
                .isFalse();
        assertThat(history.findByEntityIdOrderByVersionAsc(request.getId())).hasSize(1);
    }

    @Test
    void rowHeldByAnotherTransactionIsSkippedWithoutBlocking() throws Exception {
        WhitelistRequest request = pending(uniqueEmail(), NOW);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            Future<?> holder = executor.submit(() -> transactions.executeWithoutResult(transaction -> {
                requests.findByIdForUpdate(request.getId()).orElseThrow();
                locked.countDown();
                await(release);
            }));
            assertThat(locked.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
            try {
                Future<Boolean> skipped = java.util.concurrent.CompletableFuture.supplyAsync(
                        () -> expiration.expire(request.getId(), NOW));
                assertThat(skipped.get(5, TimeUnit.SECONDS)).isFalse();
                assertThat(history.findByEntityIdOrderByVersionAsc(request.getId())).isEmpty();
            } finally {
                release.countDown();
            }
            holder.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        }
        assertThat(expiration.expire(request.getId(), NOW)).isTrue();
    }

    @Test
    void rollbackRestoresPendingAndRemovesTheAuditSnapshot() {
        WhitelistRequest request = pending(uniqueEmail(), NOW);
        assertThatThrownBy(() -> transactions.executeWithoutResult(transaction -> {
            assertThat(expiration.expire(request.getId(), NOW)).isTrue();
            throw new IllegalStateException("Intentional rollback");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(status(request.getId())).isEqualTo(RequestStatus.PENDING);
        assertThat(history.findByEntityIdOrderByVersionAsc(request.getId())).isEmpty();
        assertThat(expiration.expire(request.getId(), NOW)).isTrue();
    }

    @Test
    void candidateSelectionIsBoundedAndExcludesFutureRows(TestReporter reporter) {
        Instant cutoff = Instant.parse("2000-01-01T00:00:00Z");
        List<UUID> overdue = java.util.stream.IntStream.range(0, 5)
                .mapToObj(index -> pending(uniqueEmail(), cutoff.minusSeconds(1)).getId())
                .sorted(Comparator.comparing(UUID::toString)).toList();
        WhitelistRequest future = pending(uniqueEmail(), cutoff.plusSeconds(1));
        try {
            // Same expiration time on every row, so the id breaks the ties.
            List<DueRequest> first = expiration.findDue(cutoff, null, 2);
            assertThat(first).extracting(DueRequest::id)
                    .containsExactlyElementsOf(overdue.subList(0, 2)).doesNotContain(future.getId());
            List<DueRequest> second = expiration.findDue(cutoff, first.getLast(), 2);
            assertThat(second).extracting(DueRequest::id).containsExactlyElementsOf(overdue.subList(2, 4));
            List<DueRequest> third = expiration.findDue(cutoff, second.getLast(), 2);
            assertThat(third).extracting(DueRequest::id).containsExactly(overdue.getLast());
            assertThat(expiration.findDue(cutoff, third.getLast(), 2)).isEmpty();
            var plan = jdbc.queryForList("""
                    EXPLAIN SELECT id FROM whitelist_requests
                    WHERE status = 'PENDING' AND expires_at <= ? ORDER BY expires_at, id LIMIT 2
                    """, Timestamp.from(cutoff));
            reporter.publishEntry("due-query-plan", plan.toString());
            LoggerFactory.getLogger(WhitelistRequestExpirationIT.class).info("WHITELIST_DUE_QUERY_PLAN {}", plan);
        } finally {
            // Leave no historical due fixtures behind for the real-job catch-up test.
            overdue.forEach(id -> expiration.expire(id, cutoff));
        }
        assertThat(status(future.getId())).isEqualTo(RequestStatus.PENDING);
    }

    @Test
    void cursorFollowsExpirationTimeSoARowWithASmallerIdIsNotDelayed() {
        Instant cutoff = Instant.parse("2000-01-01T00:00:00Z");
        // Twenty rows with random ids that expire one second apart, oldest first.
        List<UUID> byExpiration = java.util.stream.IntStream.range(0, 20)
                .mapToObj(index -> pending(uniqueEmail(), cutoff.minusSeconds(60 - index)).getId()).toList();
        try {
            List<DueRequest> all = expiration.findDue(cutoff, null, 50);
            assertThat(all).extracting(DueRequest::id).containsExactlyElementsOf(byExpiration);

            // The cursor sits on the row with the largest id among the first ten. Every row
            // after it expires later, so the cursor must not hold back any of them even
            // though, with random ids, some of them have a smaller id than the cursor row.
            DueRequest cursor = all.subList(0, 10).stream()
                    .max(Comparator.comparing(row -> row.id().toString())).orElseThrow();
            List<DueRequest> afterCursor = expiration.findDue(cutoff, cursor, 50);

            List<UUID> expectedLater = all.stream()
                    .filter(row -> row.expiresAt().isAfter(cursor.expiresAt()))
                    .map(DueRequest::id).toList();
            assertThat(afterCursor).extracting(DueRequest::id).containsExactlyElementsOf(expectedLater);
        } finally {
            byExpiration.forEach(id -> expiration.expire(id, cutoff));
        }
    }

    @ParameterizedTest
    @CsvSource({"ADMIN,true", "ADMIN,false", "GESTOR,true", "GESTOR,false"})
    void validReviewWinningBeforeDeadlineCannotBeExpiredAfterClockAdvances(Role role, boolean approve) throws Exception {
        WhitelistRequest request = pending(uniqueEmail(), NOW.plusSeconds(60));
        UUID reviewer = actor(role);
        CountDownLatch decisionMadeUnderLock = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        doAnswer(invocation -> {
            WhitelistRequest managed = invocation.getArgument(0);
            if (managed.getId().equals(request.getId())) {
                assertThat(managed.getStatus()).isEqualTo(approve ? RequestStatus.APPROVED : RequestStatus.REJECTED);
                decisionMadeUnderLock.countDown();
                await(allowCommit);
            }
            return proceedRepository(invocation);
        }).when(requests).save(any(WhitelistRequest.class));
        try (var executor = Executors.newSingleThreadExecutor()) {
            Future<?> review = executor.submit(() -> whitelist.resolve(reviewer, request.getId(), approve, "Reason"));
            try {
                assertThat(decisionMadeUnderLock.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
                clock.set(request.getExpiresAt().plusSeconds(1));
                assertThat(expiration.expire(request.getId(), clock.instant())).isFalse();
            } finally {
                allowCommit.countDown();
            }
            review.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        }
        assertThat(status(request.getId())).isEqualTo(approve ? RequestStatus.APPROVED : RequestStatus.REJECTED);
        assertThat(expiration.expire(request.getId(), clock.instant())).isFalse();
        assertThat(history.findByEntityIdOrderByVersionAsc(request.getId())).singleElement()
                .satisfies(snapshot -> assertThat(snapshot.getStatus()).isEqualTo(RequestStatus.PENDING));
        assertThat(countOutboxEvents(request.getId(), "WHITELIST_REQUEST_RESOLVED")).isEqualTo(1);
        assertThat(entries.existsByOrganizationIdAndEmailAndDeletedAtIsNull(TUP_ID, request.getRequestedEmail()))
                .isEqualTo(approve);
    }

    @Test
    void schedulerWinningAgainstRenewalPreservesOneReplacement() throws Exception {
        WhitelistRequest previous = pending(uniqueEmail(), NOW);
        CountDownLatch schedulerLocked = new CountDownLatch(1);
        CountDownLatch allowExpiration = new CountDownLatch(1);
        CountDownLatch renewalObservedOldRequest = new CountDownLatch(1);
        doAnswer(invocation -> {
            Object managed = proceedRepository(invocation);
            schedulerLocked.countDown();
            await(allowExpiration);
            return managed;
        }).when(requests).findDueByIdForUpdate(previous.getId(), NOW);
        doAnswer(invocation -> {
            Object identifier = proceedRepository(invocation);
            if (renewalObservedOldRequest.getCount() > 0) {
                assertThat(identifier).isEqualTo(Optional.of(previous.getId().toString()));
                renewalObservedOldRequest.countDown();
            }
            return identifier;
        }).when(requests).findPendingIdByEmail(TUP_ID.toString(), previous.getRequestedEmail());
        UUID replacement;
        try (var executor = Executors.newFixedThreadPool(2)) {
            Future<Boolean> scheduler = executor.submit(() -> expiration.expire(previous.getId(), NOW));
            try {
                assertThat(schedulerLocked.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
                Future<UUID> renewal = executor.submit(() -> whitelist.request(previous.getRequestedBy(),
                        previous.getRequestedEmail(), "Retry"));
                assertThat(renewalObservedOldRequest.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
                allowExpiration.countDown();
                assertThat(scheduler.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
                replacement = renewal.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            } finally {
                allowExpiration.countDown();
            }
        }
        assertRenewalRaceOutcome(previous, replacement);
    }

    @Test
    void renewalWinningAgainstSchedulerPreservesOneReplacement() throws Exception {
        WhitelistRequest previous = pending(uniqueEmail(), NOW);
        CountDownLatch renewalLocked = new CountDownLatch(1);
        CountDownLatch allowRenewal = new CountDownLatch(1);
        doAnswer(invocation -> {
            Object managed = proceedRepository(invocation);
            renewalLocked.countDown();
            await(allowRenewal);
            return managed;
        }).when(requests).findByOrganizationIdAndIdForUpdate(TUP_ID, previous.getId());
        UUID replacement;
        try (var executor = Executors.newSingleThreadExecutor()) {
            Future<UUID> renewal = executor.submit(() -> whitelist.request(previous.getRequestedBy(),
                    previous.getRequestedEmail(), "Retry"));
            try {
                assertThat(renewalLocked.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
                assertThat(expiration.expire(previous.getId(), NOW)).isFalse();
            } finally {
                allowRenewal.countDown();
            }
            replacement = renewal.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        }
        assertRenewalRaceOutcome(previous, replacement);
    }

    private void assertRenewalRaceOutcome(WhitelistRequest previous, UUID replacement) {
        assertThat(replacement).isNotEqualTo(previous.getId());
        assertThat(status(previous.getId())).isEqualTo(RequestStatus.EXPIRED);
        assertThat(status(replacement)).isEqualTo(RequestStatus.PENDING);
        assertOnePending(previous.getRequestedEmail());
        assertThat(history.findByEntityIdOrderByVersionAsc(previous.getId())).hasSize(1);
        assertThat(history.findByEntityIdOrderByVersionAsc(replacement)).isEmpty();
        assertThat(expiration.expire(previous.getId(), NOW)).isFalse();
        assertThat(expiration.expire(replacement, NOW)).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"-1,true", "0,false", "1,false"})
    void mysqlFractionalDeadlineControlsResolutionAtThePersistedBoundary(long offsetNanos, boolean resolvable) {
        Instant original = NOW.plusSeconds(60).plusNanos(123_456_789);
        WhitelistRequest inserted = pending(uniqueEmail(), original);
        WhitelistRequest loaded = requests.findById(inserted.getId()).orElseThrow();
        Instant stored = loaded.getExpiresAt();
        assertThat(stored.getNano()).isNotZero();
        assertThat(stored.getNano() % 1_000).isZero();
        assertThat(Duration.between(original, stored).abs()).isLessThanOrEqualTo(Duration.ofNanos(1_000));
        clock.set(stored.plusNanos(offsetNanos));
        assertThat(loaded.isDue(clock.instant())).isEqualTo(!resolvable);
        UUID reviewer = actor(Role.ADMIN);
        if (resolvable) {
            whitelist.resolve(reviewer, loaded.getId(), true, null);
            assertThat(status(loaded.getId())).isEqualTo(RequestStatus.APPROVED);
        } else {
            long outboxBefore = totalOutboxEvents();
            assertThatThrownBy(() -> whitelist.resolve(reviewer, loaded.getId(), true, null))
                    .isInstanceOfSatisfying(ApiException.class,
                            failure -> assertThat(failure.getType()).isEqualTo(ErrorTypes.WHITELIST_REQUEST_EXPIRED));
            assertThat(status(loaded.getId())).isEqualTo(RequestStatus.PENDING);
            assertThat(totalOutboxEvents()).isEqualTo(outboxBefore);
            assertThat(expiration.expire(loaded.getId(), clock.instant())).isTrue();
        }
    }

    @Test
    void realLockedJobIsBoundedAndCatchesUpAfterRestart() {
        // This earlier cutoff isolates the job's fixtures from other suites' pending rows.
        Instant cutoff = Instant.parse("2000-01-01T00:00:00Z");
        List<UUID> ids = List.of(pending(uniqueEmail(), cutoff).getId(), pending(uniqueEmail(), cutoff).getId(),
                pending(uniqueEmail(), cutoff).getId());
        var properties = new WhitelistRequestProperties(Duration.ofDays(7), Duration.ofMinutes(5),
                Duration.ofMinutes(4), 1, true);
        var first = new WhitelistRequestExpirationJob(expirationLock, expiration, properties,
                Clock.fixed(cutoff, ZoneOffset.UTC));
        first.expirePending();
        assertThat(ids.stream().filter(id -> status(id) == RequestStatus.EXPIRED).count()).isEqualTo(1);
        var restarted = new WhitelistRequestExpirationJob(expirationLock, expiration, properties,
                Clock.fixed(cutoff, ZoneOffset.UTC));
        restarted.expirePending();
        restarted.expirePending();
        for (UUID id : ids) {
            assertThat(status(id)).isEqualTo(RequestStatus.EXPIRED);
            assertThat(history.findByEntityIdOrderByVersionAsc(id)).hasSize(1);
        }
    }

    private void assertOnePending(String email) {
        assertThat(requests.findPendingIdByEmail(TUP_ID.toString(), email)).isPresent();
        assertThat(requests.findAllByOrganizationIdAndStatus(TUP_ID, RequestStatus.PENDING))
                .filteredOn(row -> row.getRequestedEmail().equals(email))
                .hasSize(1);
    }

    /** Preserve the spy's Spring Data delegate: repository interface methods have no concrete real method. */
    private Object proceedRepository(InvocationOnMock invocation) throws Throwable {
        return mockingDetails(requests).getMockCreationSettings().getDefaultAnswer().answer(invocation);
    }

    @SafeVarargs
    private final <T> List<T> race(Callable<? extends T>... attempts) throws Exception {
        CountDownLatch ready = new CountDownLatch(attempts.length);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(attempts.length)) {
            List<Future<? extends T>> futures = new ArrayList<>();
            for (Callable<? extends T> attempt : attempts) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    await(start);
                    return attempt.call();
                }));
            }
            assertThat(ready.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<T> outcomes = new ArrayList<>();
            for (Future<? extends T> future : futures) {
                outcomes.add(future.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS));
            }
            return outcomes;
        } finally {
            start.countDown();
        }
    }

    private void await(CountDownLatch latch) {
        try {
            if (!latch.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for race coordination");
            }
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError(failure);
        }
    }
}
