package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * TokenStore#checkRateLimit, the mechanism shared by all four rate-limit
 * budgets. The test profile sets lockout base=1s, max=3s, strike-ttl=10s
 * (see application-test.properties) so this can wait out real lockouts.
 * Most tests use resetOnLock=true (the login mode); the budgets with no
 * success signal use false, covered by the last test.
 */
class RateLimitLockoutIT extends AbstractIntegrationTest {

    @Autowired TokenStore store;
    @Autowired StringRedisTemplate redis;

    /** Own bucket per class run: state is shared, never cleaned, across the JVM. */
    private final String bucket = "test-" + UUID.randomUUID();

    private static final Duration WINDOW = Duration.ofMinutes(15);

    @Test
    void firstOffenseLocksForTheBaseDuration() {
        String key = "k1";
        assertThat(store.checkRateLimit(bucket, key, WINDOW, 1, true)).isEmpty();

        var lock = store.checkRateLimit(bucket, key, WINDOW, 1, true);
        assertThat(lock).isPresent();
        assertThat(lock.get().toSeconds()).isEqualTo(1L);
    }

    @Test
    void repeatOffenseAfterTheLockExpiresDoublesTheLockout() throws InterruptedException {
        String key = "k2";
        strikeAndWaitOut(key, 1);   // 1st strike locks for base = 1s.

        assertThat(store.checkRateLimit(bucket, key, WINDOW, 1, true)).isEmpty(); // budget is back
        var secondLock = store.checkRateLimit(bucket, key, WINDOW, 1, true);      // 2nd strike
        assertThat(secondLock).isPresent();
        assertThat(secondLock.get().toSeconds()).isEqualTo(2L);
    }

    @Test
    void lockoutSaturatesAtTheConfiguredCap() throws InterruptedException {
        String key = "k3";
        strikeAndWaitOut(key, 1);   // 1st strike: 1s
        strikeAndWaitOut(key, 2);   // 2nd strike: 2s

        assertThat(store.checkRateLimit(bucket, key, WINDOW, 1, true)).isEmpty();
        var thirdLock = store.checkRateLimit(bucket, key, WINDOW, 1, true);       // 3rd strike would be 4s
        assertThat(thirdLock).isPresent();
        assertThat(thirdLock.get().toSeconds()).isEqualTo(3L);              // capped at max=3s
    }

    @Test
    void retryAfterReflectsRemainingLockTimeRatherThanTheFullWindow() {
        String key = "k4";
        assertThat(store.checkRateLimit(bucket, key, WINDOW, 1, true)).isEmpty();

        var lock = store.checkRateLimit(bucket, key, WINDOW, 1, true);
        assertThat(lock).isPresent();
        assertThat(lock.get()).isLessThan(WINDOW);
    }

    @Test
    void counterIsAvailableAgainOnceTheLockExpires() throws InterruptedException {
        String key = "k5";
        assertThat(store.checkRateLimit(bucket, key, WINDOW, 2, true)).isEmpty();
        assertThat(store.checkRateLimit(bucket, key, WINDOW, 2, true)).isEmpty();
        var lock = store.checkRateLimit(bucket, key, WINDOW, 2, true); // 3rd attempt exceeds max=2
        assertThat(lock).isPresent();

        awaitLockExpiry(key);

        // The full budget (2 attempts) is available again, not just one slot.
        assertThat(store.checkRateLimit(bucket, key, WINDOW, 2, true)).isEmpty();
        assertThat(store.checkRateLimit(bucket, key, WINDOW, 2, true)).isEmpty();
    }

    @Test
    void clearRateLimitResetsCounterStrikesAndLock() {
        String key = "k6";
        assertThat(store.checkRateLimit(bucket, key, WINDOW, 1, true)).isEmpty();
        assertThat(store.checkRateLimit(bucket, key, WINDOW, 1, true)).isPresent(); // locked, 1 strike

        store.clearRateLimit(bucket, key);

        // No lock left, and strikes forgotten: the next offense starts at base again.
        assertThat(store.checkRateLimit(bucket, key, WINDOW, 1, true)).isEmpty();
        var lock = store.checkRateLimit(bucket, key, WINDOW, 1, true);
        assertThat(lock).isPresent();
        assertThat(lock.get().toSeconds()).isEqualTo(1L);
    }

    @Test
    void withoutResetOnLockTheBudgetStaysSpentUntilTheWindowEnds() throws InterruptedException {
        // Reset, 2FA and activation send an e-mail per allowed attempt. If a lock
        // handed the budget back, each lock would allow `max` more e-mails
        // inside the same window, well above the old fixed bound.
        String key = "k7";
        assertThat(store.checkRateLimit(bucket, key, WINDOW, 1, false)).isEmpty();
        var firstLock = store.checkRateLimit(bucket, key, WINDOW, 1, false);
        assertThat(firstLock).isPresent();
        awaitLockExpiry(key);

        // Still inside the window: the next attempt strikes again, doubled,
        // instead of being allowed.
        var secondLock = store.checkRateLimit(bucket, key, WINDOW, 1, false);
        assertThat(secondLock).isPresent();
        assertThat(secondLock.get().toSeconds()).isEqualTo(2L);
    }

    @Test
    void strikesAreRememberedWhileOffensesKeepComing() throws InterruptedException {
        // strike-ttl=10s in the test profile. Keep offending past 10s since the
        // FIRST strike: a sliding TTL keeps the lock at the cap, a fixed one
        // would forget every strike and drop the lock back to base.
        String key = "k8";
        long start = System.nanoTime();
        while (Duration.ofNanos(System.nanoTime() - start).toMillis() < 11_000) {
            assertThat(store.checkRateLimit(bucket, key, WINDOW, 1, true)).isEmpty();
            var lock = store.checkRateLimit(bucket, key, WINDOW, 1, true);
            assertThat(lock).isPresent();
            awaitLockExpiry(key);
        }

        assertThat(store.checkRateLimit(bucket, key, WINDOW, 1, true)).isEmpty();
        var lock = store.checkRateLimit(bucket, key, WINDOW, 1, true);
        assertThat(lock).isPresent();
        assertThat(lock.get().toSeconds()).isEqualTo(3L);   // still at max=3s, not base
    }

    private void strikeAndWaitOut(String key, long expectedSeconds) throws InterruptedException {
        assertThat(store.checkRateLimit(bucket, key, WINDOW, 1, true)).isEmpty();
        var lock = store.checkRateLimit(bucket, key, WINDOW, 1, true);
        assertThat(lock).isPresent();
        assertThat(lock.get().toSeconds()).isEqualTo(expectedSeconds);
        awaitLockExpiry(key);
    }

    /**
     * Waits until Redis itself drops the lock. Redis expires keys by its own
     * wall clock, and Docker Desktop's VM clock can jump back over a second
     * when it resyncs, so a host sleep of lock + margin is not enough.
     */
    private void awaitLockExpiry(String key) throws InterruptedException {
        String lockKey = "ratelimit:lock:" + bucket + ":" + key;
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (Boolean.TRUE.equals(redis.hasKey(lockKey))) {
            assertThat(System.nanoTime()).as("lock %s never expired", lockKey).isLessThan(deadline);
            Thread.sleep(50);
        }
    }
}
