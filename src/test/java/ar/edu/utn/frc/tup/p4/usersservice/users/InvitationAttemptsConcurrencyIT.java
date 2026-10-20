package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.InvitationCodeStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;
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

/**
 * The reconciler's attempt counter against a real Redis: attempts recorded at
 * the same time by several instances are all counted, and each caller gets a
 * distinct post-increment value, so only the allowed number pass the limit.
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
        assertThat(codes.attempts(email)).isEqualTo(CONCURRENT_ATTEMPTS);
    }

    @Test
    void onlyTheAllowedNumberOfConcurrentAttemptsPassTheLimit() throws Exception {
        String email = uniqueEmail();

        List<OptionalLong> results = recordConcurrently(email);

        // The reconciler calls Courses only when the reserved value is within the budget.
        long passed = results.stream().filter(r -> r.getAsLong() <= MAX_ATTEMPTS).count();
        assertThat(passed).isEqualTo(MAX_ATTEMPTS);
    }

    @Test
    void aRefundGivesBackOneAttemptAndNeverGoesBelowZero() {
        String email = uniqueEmail();
        codes.recordAttempt(email);
        codes.recordAttempt(email);

        codes.refundAttempt(email);
        assertThat(codes.attempts(email)).isEqualTo(1);

        codes.refundAttempt(email);
        codes.refundAttempt(email);
        assertThat(codes.attempts(email)).isZero();
    }

    @Test
    void aRefundNeverRecreatesAMissingCounter() {
        String email = uniqueEmail();

        codes.refundAttempt(email);

        // A DECR on a missing key would leave "-1" behind with no TTL.
        assertThat(ephemeral.find("invitacion-intentos:" + email)).isEmpty();
    }
}
