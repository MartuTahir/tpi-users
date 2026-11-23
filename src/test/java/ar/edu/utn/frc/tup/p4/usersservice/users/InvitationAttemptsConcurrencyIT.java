package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.ReconcilerProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseRosterClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.InvitationCodeStore;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.PendingCourseReconciler;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.RosterMembership;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseRosterCheck;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserUpsertedPublisher;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Limit;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The reconciler's attempt counter against a real Redis: attempts recorded at
 * the same time by several instances are all counted, each caller gets a
 * distinct post-increment value, and a tick that reserves past the budget while
 * the last call is in flight leaves the account alone.
 */
class InvitationAttemptsConcurrencyIT extends AbstractIntegrationTest {

    /** How many instances record an attempt for the same student at once. */
    private static final int CONCURRENT_ATTEMPTS = 16;

    /** The budget used by the limit test, below the number of racers. */
    private static final int MAX_ATTEMPTS = 5;

    /** Upper bound for the whole race, so a hang fails instead of blocking the build. */
    private static final int TIMEOUT_SECONDS = 30;

    @Autowired InvitationCodeStore codes;
    @Autowired EphemeralTokenService ephemeral;

    /** How many attempts are counted for the student, read straight from Redis. */
    private long attempts(String email) {
        return ephemeral.find("invitacion-intentos:platform:" + email).map(Long::parseLong).orElse(0L);
    }

    /** Unique per test: Redis is shared between test classes with no cleanup. */
    private static String uniqueEmail() {
        return "attempts-" + UUID.randomUUID() + "@utn.edu.ar";
    }

    /** Fires every attempt at once, released by a single latch, and returns what each one got. */
    private List<OptionalLong> recordConcurrently(String email) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(CONCURRENT_ATTEMPTS);
        CountDownLatch ready = new CountDownLatch(CONCURRENT_ATTEMPTS);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<OptionalLong>> attempts = new ArrayList<>();
            for (int i = 0; i < CONCURRENT_ATTEMPTS; i++) {
                Callable<OptionalLong> attempt = () -> {
                    ready.countDown();
                    go.await();
                    return codes.recordAttempt(email);
                };
                attempts.add(pool.submit(attempt));
            }
            assertThat(ready.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            go.countDown();

            List<OptionalLong> results = new ArrayList<>();
            for (Future<OptionalLong> attempt : attempts) {
                results.add(attempt.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentAttemptsAreAllCounted() throws Exception {
        String email = uniqueEmail();

        List<OptionalLong> results = recordConcurrently(email);

        assertThat(results).allSatisfy(result -> assertThat(result).isPresent());
        // Every caller saw a different value: no two read the same count and wrote it back.
        assertThat(results.stream().mapToLong(OptionalLong::getAsLong).sorted().toArray())
                .containsExactly(LongStream.rangeClosed(1, CONCURRENT_ATTEMPTS).toArray());
        assertThat(attempts(email)).isEqualTo(CONCURRENT_ATTEMPTS);
    }

    @Test
    void aTickReservingPastTheBudgetWhileTheLastCallIsInFlightDoesNotMarkTheAccount() throws Exception {
        // The race of the review: instance A holds the last attempt and its Courses call is slow;
        // instance B ticks meanwhile and reserves a value past the budget. A then gets
        // UNAVAILABLE and refunds. B must not have marked the account for good.
        String email = uniqueEmail();
        ephemeral.save("invitacion:platform:" + email, "CODE", Duration.ofDays(1));
        for (int i = 0; i < MAX_ATTEMPTS - 1; i++) {
            codes.recordAttempt(email);
        }
        User student = User.create("Ana", "Perez", email, "hash", Role.STUDENT, "v1");
        student.activate();
        UserRepository users = mock(UserRepository.class);
        when(users.findByIdAndDeletedAtIsNull(student.getId())).thenReturn(Optional.of(student));
        when(users.findReconcilableByRoleAndStatusAfter(any(), any(), any(), any(), any(Limit.class)))
                .thenAnswer(i -> student.getReconcileGivenUpAt() == null ? List.of(student) : List.of());
        CourseRosterClient roster = mock(CourseRosterClient.class);
        CountDownLatch inFlight = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(roster.checkScoped("CODE", email, null)).thenAnswer(i -> {
            inFlight.countDown();
            assertThat(release.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            return new CourseRosterCheck(RosterMembership.UNAVAILABLE, null, null);
        });
        PendingCourseReconciler reconciler = new PendingCourseReconciler(users, codes, roster,
                mock(NotificationEventPublisher.class), mock(PlatformTransactionManager.class),
                new ReconcilerProperties(MAX_ATTEMPTS, CONCURRENT_ATTEMPTS),
                Clock.fixed(Instant.parse("2026-10-20T12:00:00Z"), ZoneOffset.UTC),
                mock(UserUpsertedPublisher.class));
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> instanceA = pool.submit(reconciler::reconcile);
            assertThat(inFlight.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

            reconciler.reconcile(); // instance B

            assertThat(student.getReconcileGivenUpAt()).as("B must not mark the account").isNull();
            assertThat(attempts(email)).as("B gave its reservation back").isEqualTo(MAX_ATTEMPTS);
            release.countDown();
            instanceA.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(student.getReconcileGivenUpAt()).isNull();
        assertThat(attempts(email)).as("A refunded: back under the budget").isEqualTo(MAX_ATTEMPTS - 1);
        verify(roster, times(1)).checkScoped("CODE", email, null);
    }

    @Test
    void aRefundGivesBackOneAttemptAndNeverGoesBelowZero() {
        String email = uniqueEmail();
        codes.recordAttempt(email);
        codes.recordAttempt(email);

        codes.refundAttempt(email);
        assertThat(attempts(email)).isEqualTo(1);

        codes.refundAttempt(email);
        codes.refundAttempt(email);
        assertThat(attempts(email)).isZero();
    }

    @Test
    void theRefundScriptTellsAZeroFromANoOp() {
        String key = "invitacion-intentos:" + uniqueEmail();
        ephemeral.increment(key, Duration.ofMinutes(1));

        // 1 -> 0 is a real decrement; on a counter that is already 0, or missing, nothing happens.
        assertThat(ephemeral.decrement(key)).isZero();
        assertThat(ephemeral.decrement(key)).isEqualTo(-1);
        assertThat(ephemeral.decrement(key + "-missing")).isEqualTo(-1);
    }

    @Test
    void aRefundNeverRecreatesAMissingCounter() {
        String email = uniqueEmail();

        codes.refundAttempt(email);

        // A DECR on a missing key would leave "-1" behind with no TTL.
        assertThat(ephemeral.find("invitacion-intentos:" + email)).isEmpty();
    }
}
