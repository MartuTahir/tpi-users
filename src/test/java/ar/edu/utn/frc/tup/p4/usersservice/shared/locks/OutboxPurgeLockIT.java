package ar.edu.utn.frc.tup.p4.usersservice.shared.locks;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.config.OutboxPurgeProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** Real Redis verifies expiring SET NX ownership and atomic stale-owner protection (#9813). */
class OutboxPurgeLockIT extends AbstractIntegrationTest {

    @Autowired OutboxPurgeLock lock;
    @Autowired StringRedisTemplate redis;

    @AfterEach
    void clearTestLease() {
        redis.delete(OutboxPurgeLock.KEY);
    }

    @Test
    void onlyOneOwnerAcquiresAndOnlyThatOwnerCanReleaseOrRenew() {
        String first = UUID.randomUUID().toString();
        String second = UUID.randomUUID().toString();
        assertThat(lock.acquire(first)).isTrue();
        assertThat(lock.acquire(second)).isFalse();
        assertThat(redis.getExpire(OutboxPurgeLock.KEY, TimeUnit.MILLISECONDS))
                .isPositive().isLessThanOrEqualTo(Duration.ofMinutes(5).toMillis());
        assertThat(lock.renew(second)).isFalse();
        lock.release(second);
        assertThat(redis.opsForValue().get(OutboxPurgeLock.KEY)).isEqualTo(first);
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
        assertThat(redis.expire(OutboxPurgeLock.KEY, Duration.ZERO)).isTrue();
        assertThat(lock.acquire(current)).isTrue();
        lock.release(stale);
        assertThat(lock.renew(stale)).isFalse();
        assertThat(redis.opsForValue().get(OutboxPurgeLock.KEY)).isEqualTo(current);
    }

    @Test
    void configuredLeaseTtlIsAppliedOnAcquisitionAndOnRenewal() {
        var properties = new OutboxPurgeProperties(false, Duration.ofDays(7), Duration.ofHours(1), 500, 100,
                Duration.ofSeconds(10));
        var configured = new OutboxPurgeLock(redis, properties);
        String owner = UUID.randomUUID().toString();
        assertThat(configured.acquire(owner)).isTrue();
        assertThat(redis.getExpire(OutboxPurgeLock.KEY, TimeUnit.MILLISECONDS))
                .isPositive().isLessThanOrEqualTo(10_000L);
        // Shrink the TTL by hand; a renewal must restore the configured lease.
        assertThat(redis.expire(OutboxPurgeLock.KEY, Duration.ofSeconds(2))).isTrue();
        assertThat(configured.renew(owner)).isTrue();
        assertThat(redis.getExpire(OutboxPurgeLock.KEY, TimeUnit.MILLISECONDS))
                .isGreaterThan(2_000L).isLessThanOrEqualTo(10_000L);
    }
}
