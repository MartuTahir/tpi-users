package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.DeviceHistoryStore;
import org.junit.jupiter.api.Test;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.impl.RedisDeviceHistoryStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

/** The two sides of a user-browser pair, kept in Redis under a configurable retention. */
class RedisDeviceHistoryStoreIT extends AbstractIntegrationTest {

    private static final Duration RETENTION = Duration.ofDays(30);

    @Autowired DeviceHistoryStore store;
    @Autowired StringRedisTemplate redis;

    @Test
    void a_pair_is_readable_from_both_sides() {
        UUID user = UUID.randomUUID();
        String device = UUID.randomUUID().toString();
        Instant now = Instant.now();

        store.record(user, device, now, RETENTION);

        assertThat(store.devicesOf(user, now)).containsOnlyKeys(device);
        assertThat(store.usersOf(device, now)).containsOnlyKeys(user);
    }

    @Test
    void a_later_login_keeps_the_first_time_the_pair_was_seen() {
        UUID user = UUID.randomUUID();
        String device = UUID.randomUUID().toString();
        Instant first = Instant.now().minus(Duration.ofDays(5)).truncatedTo(ChronoUnit.MILLIS);

        store.record(user, device, first, RETENTION);
        store.record(user, device, first.plus(Duration.ofDays(4)), RETENTION);

        assertThat(store.devicesOf(user, first.plus(Duration.ofDays(4)))).containsEntry(device, first);
    }

    @Test
    void an_expired_pair_is_not_returned_and_a_new_login_starts_it_again() {
        UUID user = UUID.randomUUID();
        String device = UUID.randomUUID().toString();
        Instant first = Instant.now().minus(Duration.ofDays(100)).truncatedTo(ChronoUnit.MILLIS);
        // Written in the past with a short life, so it is expired by now.
        store.record(user, device, first, Duration.ofDays(60));
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

        assertThat(store.devicesOf(user, now)).isEmpty();
        assertThat(store.usersOf(device, now)).isEmpty();

        store.record(user, device, now, RETENTION);
        assertThat(store.devicesOf(user, now)).containsEntry(device, now);
    }

    @Test
    void an_expired_pair_is_removed_from_both_hashes_by_the_next_login_that_touches_them() {
        UUID expiredUser = UUID.randomUUID();
        UUID otherUser = UUID.randomUUID();
        String sharedDevice = UUID.randomUUID().toString();
        String newDevice = UUID.randomUUID().toString();
        Instant past = Instant.now().minus(Duration.ofDays(100)).truncatedTo(ChronoUnit.MILLIS);
        // Expired pair; its hashes live on because the key TTL counts from now.
        store.record(expiredUser, sharedDevice, past, Duration.ofDays(60));
        assertThat(redis.opsForHash().get("device-users:" + sharedDevice, expiredUser.toString())).isNotNull();

        // Another user keeps the device hash alive, and the expired user opens a new device.
        store.record(otherUser, sharedDevice, Instant.now(), RETENTION);
        store.record(expiredUser, newDevice, Instant.now(), RETENTION);

        assertThat(redis.opsForHash().get("device-users:" + sharedDevice, expiredUser.toString())).isNull();
        assertThat(redis.opsForHash().get("device-users:" + sharedDevice, otherUser.toString())).isNotNull();
        assertThat(redis.opsForHash().get("user-devices:" + expiredUser, sharedDevice)).isNull();
        assertThat(redis.opsForHash().get("user-devices:" + expiredUser, newDevice)).isNotNull();
    }

    @Test
    void several_instances_writing_at_once_lose_no_pair_and_keep_the_first_time_seen() throws Exception {
        String device = UUID.randomUUID().toString();
        Instant first = Instant.now().minus(Duration.ofDays(2)).truncatedTo(ChronoUnit.MILLIS);
        Instant later = first.plus(Duration.ofDays(1));
        List<UUID> users = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            users.add(UUID.randomUUID());
        }
        // Two stores on the same Redis stand for two instances of the service.
        List<DeviceHistoryStore> instances = List.of(store, new RedisDeviceHistoryStore(redis));
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<CompletableFuture<Void>> writes = new ArrayList<>();
            for (int i = 0; i < users.size(); i++) {
                UUID user = users.get(i);
                DeviceHistoryStore instance = instances.get(i % 2);
                // Each user logs in twice, in order; different users and instances race each other.
                writes.add(CompletableFuture.runAsync(() -> instance.record(user, device, first, RETENTION), pool)
                        .thenRunAsync(() -> instance.record(user, device, later, RETENTION), pool));
            }
            CompletableFuture.allOf(writes.toArray(new CompletableFuture[0])).get();
        } finally {
            pool.shutdown();
        }

        assertThat(store.usersOf(device, later)).containsOnlyKeys(users.toArray(new UUID[0]))
                .allSatisfy((user, seen) -> assertThat(seen).isEqualTo(first));
        for (UUID user : users) {
            assertThat(store.devicesOf(user, later)).containsEntry(device, first);
        }
    }

    @Test
    void two_users_of_the_same_device_see_each_other() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        String device = UUID.randomUUID().toString();
        Instant now = Instant.now();

        store.record(a, device, now, RETENTION);
        store.record(b, device, now, RETENTION);

        assertThat(store.usersOf(device, now)).containsOnlyKeys(a, b);
    }
}
