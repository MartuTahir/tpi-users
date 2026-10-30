package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.impl.RedisTokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.config.LockoutProperties;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;

import java.time.Duration;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** Real Redis regression tests; no shared services, real credentials or day-long sleeps. */
class RefreshRevocationIntegrityIT {
    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine")
            .withExposedPorts(6379);
    private static LettuceConnectionFactory connection;
    private StringRedisTemplate redis;
    private RedisTokenStore store;
    private UUID user;

    @BeforeAll
    static void startRedis() {
        REDIS.start();
        connection = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        connection.afterPropertiesSet();
    }

    @AfterAll
    static void stopRedis() {
        if (connection != null) {
            connection.destroy();
        }
        REDIS.stop();
    }

    @BeforeEach
    void prepare() {
        redis = new StringRedisTemplate(connection);
        store = new RedisTokenStore(redis, JsonMapper.builder().findAndAddModules().build(),
                mock(LockoutProperties.class));
        user = UUID.randomUUID();
    }

    @Test
    void thirtyDayFamilyIsNotShortenedByOneDayIssuanceOrRepeatedRevocation() {
        String family = UUID.randomUUID().toString();
        var data = new TokenStore.RefreshData(user, "device-a", family);
        store.saveRefresh("long-" + family, data, Duration.ofDays(30));
        store.saveRefresh("short-" + family, data, Duration.ofDays(1));
        store.revokeFamily(family);
        long first = redis.getExpire("refresh:familia-revocada:" + family, TimeUnit.MILLISECONDS);
        assertThat(first).isGreaterThan(Duration.ofDays(29).toMillis());
        store.revokeFamily(family);
        assertThat(redis.getExpire("refresh:familia-revocada:" + family, TimeUnit.MILLISECONDS))
                .isGreaterThanOrEqualTo(first - 1000);
        assertThat(store.isFamilyRevoked(family)).isTrue();
        assertThatThrownBy(() -> store.saveRefresh("late-" + family, data, Duration.ofDays(30)))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void maliciousReuseClosesOnlyTheBoundSessionAndPreservesGrace() {
        String family = UUID.randomUUID().toString();
        saveSession("device-a", family);
        saveSession("device-b", "independent");
        String token = "old-" + family;
        store.saveRefresh(token, new TokenStore.RefreshData(user, "device-a", family), Duration.ofDays(30));
        assertThat(store.rotateRefresh(token, "successor-" + family, Duration.ofDays(1), Duration.ofSeconds(10)))
                .isInstanceOf(TokenStore.RotationResult.Rotated.class);
        assertThat(store.rotateRefresh(token, "ignored", Duration.ofDays(1), Duration.ofSeconds(10)))
                .isInstanceOf(TokenStore.RotationResult.Retried.class);
        assertThat(store.findSession(user, "device-a")).isPresent();
        redis.delete("rotado:gracia:refresh:" + token);
        assertThat(store.rotateRefresh(token, "ignored", Duration.ofDays(1), Duration.ZERO))
                .isInstanceOf(TokenStore.RotationResult.Reused.class);
        store.revokeFamily(family);
        assertThat(store.findSession(user, "device-a")).isEmpty();
        assertThat(store.findSession(user, "device-b")).isPresent();
        assertThat(store.isFamilyRevoked("independent")).isFalse();
    }

    @Test
    void familyOwnershipCannotBeReboundToAnotherDevice() {
        String family = UUID.randomUUID().toString();
        store.saveRefresh("first-" + family, new TokenStore.RefreshData(user, "a", family), Duration.ofDays(30));
        assertThatThrownBy(() -> store.saveRefresh("second-" + family,
                new TokenStore.RefreshData(UUID.randomUUID(), "b", family), Duration.ofDays(1)))
                .isInstanceOf(RuntimeException.class);
        assertThat(store.refresh("second-" + family)).isEmpty();
    }

    @Test
    void legacyRevocationUsesBoundedMaximumRatherThanCurrentParameter() {
        String family = UUID.randomUUID().toString();
        store.revokeFamily(family);
        assertThat(redis.getExpire("refresh:familia-revocada:" + family, TimeUnit.MILLISECONDS))
                .isBetween(Duration.ofDays(29).toMillis(), Duration.ofDays(30).toMillis());
    }

    @Test
    void dayEightStillRejectsThirtyDayTokenWithControlledExpiryAdvancement() {
        Clock clock = Clock.fixed(Instant.parse("2026-10-30T00:00:00Z"), ZoneOffset.UTC);
        String family = UUID.randomUUID().toString();
        String jti = "day-eight-" + family;
        saveSession("device-a", family);
        store.saveRefresh(jti, new TokenStore.RefreshData(user, "device-a", family), Duration.ofDays(30));
        store.revokeFamily(family);
        Clock dayEight = Clock.offset(clock, Duration.ofDays(8));
        Duration elapsed = Duration.between(clock.instant(), dayEight.instant());
        // Redis has no adjustable clock: age only this fixture's keys by the controlled duration.
        for (String key : java.util.List.of("refresh:" + jti, "refresh-family:v1:" + family,
                "refresh:familia-revocada:" + family)) {
            long remaining = redis.getExpire(key, TimeUnit.MILLISECONDS);
            redis.expire(key, Duration.ofMillis(remaining).minus(elapsed));
        }
        assertThat(store.refresh(jti)).isPresent();
        assertThat(store.isFamilyRevoked(family)).isTrue();
        assertThat(store.findSession(user, "device-a")).isEmpty();
        assertThatThrownBy(() -> store.saveRefresh("late-" + family,
                new TokenStore.RefreshData(user, "device-a", family), Duration.ofDays(1)))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void concurrentSaveAndRevokeCannotResurrectFamily() throws Exception {
        String family = UUID.randomUUID().toString();
        var data = new TokenStore.RefreshData(user, "a", family);
        store.saveRefresh("original-" + family, data, Duration.ofDays(30));
        try (var nodes = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var start = new java.util.concurrent.CyclicBarrier(2);
            var save = nodes.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                try {
                    store.saveRefresh("concurrent-" + family, data, Duration.ofDays(1));
                } catch (RuntimeException closed) {
                    assertThat(store.isFamilyRevoked(family)).isTrue();
                }
                return true;
            });
            var revoke = nodes.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                store.revokeFamily(family);
                return true;
            });
            assertThat(save.get(10, TimeUnit.SECONDS)).isTrue();
            assertThat(revoke.get(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(store.isFamilyRevoked(family)).isTrue();
        assertThat(redis.getExpire("refresh:familia-revocada:" + family, TimeUnit.DAYS)).isGreaterThan(28);
    }

    private void saveSession(String sid, String family) {
        Instant now = Instant.now();
        store.saveSession(user, new TokenStore.SessionData(sid, family, null, null, null, null, now, now, 0L),
                Duration.ofDays(30));
    }
}
