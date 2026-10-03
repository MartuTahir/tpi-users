package ar.edu.utn.frc.tup.p4.usersservice.shared.locks;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.config.WhitelistRequestProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Real Redis verifies expiring SET NX ownership and atomic stale-owner protection. */
class WhitelistRequestExpirationLockIT extends AbstractIntegrationTest {

    @Autowired WhitelistRequestExpirationLock lock;
    @Autowired StringRedisTemplate redis;

    @AfterEach
    void clearTestLease() {
        redis.delete(WhitelistRequestExpirationLock.KEY);
    }

    @Test
    void onlyOneOwnerAcquiresAndOnlyThatOwnerCanReleaseOrRenew() {
        String first = UUID.randomUUID().toString();
        String second = UUID.randomUUID().toString();
        assertThat(lock.acquire(first)).isTrue();
        assertThat(lock.acquire(second)).isFalse();
        assertThat(redis.getExpire(WhitelistRequestExpirationLock.KEY, TimeUnit.MILLISECONDS))
                .isPositive().isLessThanOrEqualTo(Duration.ofMinutes(4).toMillis());
        assertThat(lock.renew(second)).isFalse();
        lock.release(second);
        assertThat(redis.opsForValue().get(WhitelistRequestExpirationLock.KEY)).isEqualTo(first);
        assertThat(lock.renew(first)).isTrue();
        lock.release(first);
        assertThat(lock.acquire(second)).isTrue();
    }

    @Test
    void expiredOwnerCannotDeleteOrRenewTheNewOwnersLease() {
        String stale = UUID.randomUUID().toString();
        String current = UUID.randomUUID().toString();
        assertThat(lock.acquire(stale)).isTrue();
        // Trigger Redis's actual expiry path immediately, without a timing-dependent sleep.
        assertThat(redis.expire(WhitelistRequestExpirationLock.KEY, Duration.ZERO)).isTrue();
        assertThat(lock.acquire(current)).isTrue();
        lock.release(stale);
        assertThat(lock.renew(stale)).isFalse();
        assertThat(redis.opsForValue().get(WhitelistRequestExpirationLock.KEY)).isEqualTo(current);
    }

    @Test
    void configuredLeaseTtlIsAppliedAtomicallyOnAcquisition() {
        var properties = new WhitelistRequestProperties(Duration.ofDays(7), Duration.ofMinutes(5),
                Duration.ofSeconds(10), 100, false);
        var configured = new WhitelistRequestExpirationLock(redis, properties);
        assertThat(configured.acquire(UUID.randomUUID().toString())).isTrue();
        assertThat(redis.getExpire(WhitelistRequestExpirationLock.KEY, TimeUnit.MILLISECONDS))
                .isPositive().isLessThanOrEqualTo(10_000L);
    }

    @Test
    void crashedOwnersLeaseNaturallyExpiresAndAllowsRecovery() {
        var properties = new WhitelistRequestProperties(Duration.ofDays(7), Duration.ofMinutes(5),
                Duration.ofMillis(100), 100, false);
        var recovering = new WhitelistRequestExpirationLock(redis, properties);
        String crashed = UUID.randomUUID().toString();
        String replacement = UUID.randomUUID().toString();
        assertThat(recovering.acquire(crashed)).isTrue();
        await().atMost(Duration.ofSeconds(5)).until(() -> lock.acquire(replacement));
        recovering.release(crashed);
        assertThat(redis.opsForValue().get(WhitelistRequestExpirationLock.KEY)).isEqualTo(replacement);
    }
}
