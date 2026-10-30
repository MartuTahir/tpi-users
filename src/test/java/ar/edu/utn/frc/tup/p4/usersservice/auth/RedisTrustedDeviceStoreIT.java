package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TrustedDeviceData;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TrustedDeviceStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TrustedDeviceStore.Rotation;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DEC-56: the atomic scripts of the trusted-device store against a real Redis: rotation, reuse
 * and grace, the ranking by last use, the hard ceiling, mass revocation and its undo.
 */
class RedisTrustedDeviceStoreIT extends AbstractIntegrationTest {

    private static final int HARD_CEILING = 10;

    @Autowired TrustedDeviceStore store;
    @Autowired StringRedisTemplate redis;

    private static TrustedDeviceData device(String hash, long at) {
        return new TrustedDeviceData(UUID.randomUUID().toString(), hash, at, "Windows", "Chrome", "Windows",
                "10.0.0.1", "AR", "Cordoba", at, at, null, 0L);
    }

    private static String hash() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private TrustedDeviceData register(UUID user, int max) {
        TrustedDeviceData device = device(hash(), System.currentTimeMillis());
        store.register(user, device, max);
        return device;
    }

    @Test
    void a_registered_device_is_listed_found_and_expires_in_ten_days() {
        UUID user = UUID.randomUUID();
        TrustedDeviceData device = register(user, 5);

        assertThat(store.find(user, device.id())).contains(device);
        assertThat(store.list(user)).containsExactly(device);
        Long ttl = redis.getExpire("trusted_device:" + user + ":" + device.id(), TimeUnit.DAYS);
        assertThat(ttl).isBetween(9L, 10L);
    }

    @Test
    void only_the_hash_of_the_token_is_stored() {
        UUID user = UUID.randomUUID();
        String secretToken = "T".repeat(43);
        store.register(user, device("hash-of-" + secretToken.hashCode(), System.currentTimeMillis()), 5);

        assertThat(redis.keys("*" + secretToken + "*")).isEmpty();
    }

    @Test
    void rotating_replaces_the_token_and_the_old_one_is_a_grace_replay_at_first() {
        UUID user = UUID.randomUUID();
        TrustedDeviceData device = register(user, 5);
        String next = hash();

        Rotation first = store.rotate(user, device.tokenHash(), next, "Windows", 5);

        assertThat(first).isInstanceOf(Rotation.Rotated.class);
        assertThat(store.find(user, device.id()).orElseThrow().tokenHash()).isEqualTo(next);
        assertThat(store.rotate(user, device.tokenHash(), hash(), "Windows", 5))
                .isInstanceOf(Rotation.GraceReplay.class);
        // The winner's token keeps working.
        assertThat(store.rotate(user, next, hash(), "Windows", 5)).isInstanceOf(Rotation.Rotated.class);
    }

    @Test
    void an_old_token_presented_after_the_grace_window_is_a_reuse() {
        UUID user = UUID.randomUUID();
        TrustedDeviceData device = register(user, 5);
        store.rotate(user, device.tokenHash(), hash(), "Windows", 5);
        long longAgo = System.currentTimeMillis() - 60_000;
        redis.opsForValue().set("rotado:trusted_device:" + device.tokenHash(),
                user + ":" + device.id() + ":" + longAgo);

        Rotation again = store.rotate(user, device.tokenHash(), hash(), "Windows", 5);

        assertThat(again).isEqualTo(new Rotation.Reused(device.id()));
    }

    @Test
    void a_rotated_token_of_another_user_is_unknown_and_touches_nothing() {
        UUID owner = UUID.randomUUID();
        UUID intruder = UUID.randomUUID();
        TrustedDeviceData device = register(owner, 5);

        assertThat(store.rotate(intruder, device.tokenHash(), hash(), "Windows", 5))
                .isInstanceOf(Rotation.Unknown.class);

        assertThat(store.find(owner, device.id())).contains(device);
        assertThat(store.rotate(owner, device.tokenHash(), hash(), "Windows", 5))
                .isInstanceOf(Rotation.Rotated.class);
    }

    @Test
    void another_operating_system_is_unknown_and_does_not_rotate() {
        UUID user = UUID.randomUUID();
        TrustedDeviceData device = register(user, 5);

        assertThat(store.rotate(user, device.tokenHash(), hash(), "Android", 5))
                .isInstanceOf(Rotation.Unknown.class);

        assertThat(store.find(user, device.id())).contains(device);
        assertThat(store.rotate(user, device.tokenHash(), hash(), "Windows", 5))
                .isInstanceOf(Rotation.Rotated.class);
    }

    @Test
    void an_unknown_token_is_unknown() {
        assertThat(store.rotate(UUID.randomUUID(), hash(), hash(), "Windows", 5))
                .isInstanceOf(Rotation.Unknown.class);
    }

    @Test
    void registering_past_the_limit_discards_the_least_recently_used() {
        UUID user = UUID.randomUUID();
        long now = System.currentTimeMillis();
        TrustedDeviceData oldest = device(hash(), now - 3000);
        TrustedDeviceData middle = device(hash(), now - 2000);
        TrustedDeviceData newest = device(hash(), now - 1000);
        store.register(user, oldest, 3);
        store.register(user, middle, 3);
        store.register(user, newest, 3);

        List<String> evicted = store.register(user, device(hash(), now), 3);

        assertThat(evicted).containsExactly(oldest.id());
        assertThat(store.find(user, oldest.id())).isEmpty();
        assertThat(store.list(user)).hasSize(3);
    }

    @Test
    void a_device_ranked_beyond_a_lowered_limit_is_honoured_and_the_others_are_trimmed() {
        UUID user = UUID.randomUUID();
        long now = System.currentTimeMillis();
        TrustedDeviceData stale = device(hash(), now - 3000);
        store.register(user, stale, 5);
        store.register(user, device(hash(), now - 2000), 5);
        store.register(user, device(hash(), now - 1000), 5);

        Rotation result = store.rotate(user, stale.tokenHash(), hash(), "Windows", 2);
        List<String> trimmed = store.trim(user, 2);

        assertThat(result).isInstanceOf(Rotation.Rotated.class);
        assertThat(trimmed).hasSize(1);
        assertThat(store.find(user, stale.id())).isPresent();
        assertThat(store.list(user)).hasSize(2);
    }

    @Test
    void the_device_in_use_survives_a_lowered_limit_because_rotating_makes_it_the_newest() {
        UUID user = UUID.randomUUID();
        long now = System.currentTimeMillis();
        TrustedDeviceData current = device(hash(), now - 5000);
        store.register(user, current, 5);
        store.register(user, device(hash(), now - 4000), 5);
        store.register(user, device(hash(), now - 3000), 5);
        store.register(user, device(hash(), now - 2000), 5);

        // Ranked fourth of four: it would be dropped for a limit of 3, but it is the MOST
        // recent after rotating, so the trim that follows keeps it and removes the oldest.
        assertThat(store.rotate(user, current.tokenHash(), hash(), "Windows", 4))
                .isInstanceOf(Rotation.Rotated.class);
        List<String> trimmed = store.trim(user, 2);

        assertThat(trimmed).hasSize(2);
        assertThat(store.find(user, current.id())).isPresent();
        assertThat(store.list(user)).hasSize(2);
    }

    @Test
    void trim_to_zero_removes_everything_and_a_limit_of_zero_never_honours_a_token() {
        UUID user = UUID.randomUUID();
        TrustedDeviceData device = register(user, 5);
        register(user, 5);

        assertThat(store.rotate(user, device.tokenHash(), hash(), "Windows", 0))
                .isEqualTo(new Rotation.Dropped(device.id()));
        assertThat(store.trim(user, 0)).hasSize(1);
        assertThat(store.list(user)).isEmpty();
    }

    @Test
    void the_hard_ceiling_holds_whatever_limit_is_asked_for() {
        UUID user = UUID.randomUUID();
        for (int i = 0; i < HARD_CEILING + 5; i++) {
            store.register(user, device(hash(), System.currentTimeMillis() + i), 500);
        }

        assertThat(store.list(user)).hasSize(HARD_CEILING);
        assertThat(store.trim(user, 500)).isEmpty();
    }

    @Test
    void revoking_all_removes_the_devices_and_their_tokens_and_stamps_the_moment() {
        UUID user = UUID.randomUUID();
        TrustedDeviceData one = register(user, 5);
        TrustedDeviceData two = register(user, 5);

        List<String> removed = store.revokeAll(user);

        assertThat(removed).containsExactlyInAnyOrder(one.id(), two.id());
        assertThat(store.list(user)).isEmpty();
        assertThat(store.rotate(user, one.tokenHash(), hash(), "Windows", 5)).isInstanceOf(Rotation.Unknown.class);
        assertThat(redis.hasKey("trusted_devices_revoked_at:" + user)).isTrue();
        assertThat(store.revokeAll(user)).isEmpty();
    }

    @Test
    void revoking_one_user_does_not_touch_another_who_trusts_the_same_browser() {
        UUID ana = UUID.randomUUID();
        UUID beto = UUID.randomUUID();
        TrustedDeviceData forBeto = register(beto, 5);
        register(ana, 5);

        store.revokeAll(ana);

        assertThat(store.find(beto, forBeto.id())).isPresent();
    }

    @Test
    void a_token_issued_before_the_last_mass_revocation_is_void() {
        UUID user = UUID.randomUUID();
        TrustedDeviceData device = device(hash(), System.currentTimeMillis() - 10_000);
        store.register(user, device, 5);
        redis.opsForValue().set("trusted_devices_revoked_at:" + user, String.valueOf(System.currentTimeMillis()));

        assertThat(store.rotate(user, device.tokenHash(), hash(), "Windows", 5)).isInstanceOf(Rotation.Unknown.class);
        assertThat(store.find(user, device.id())).isEmpty();
    }

    @Test
    void a_device_registered_in_the_same_millisecond_as_the_last_revocation_survives_its_first_rotation() {
        UUID user = UUID.randomUUID();
        long moment = System.currentTimeMillis();
        redis.opsForValue().set("trusted_devices_revoked_at:" + user, String.valueOf(moment));
        TrustedDeviceData device = device(hash(), moment);
        store.register(user, device, 5);

        assertThat(store.rotate(user, device.tokenHash(), hash(), "Windows", 5)).isInstanceOf(Rotation.Rotated.class);
        assertThat(store.find(user, device.id())).isPresent();
    }

    @Test
    void a_device_registered_one_millisecond_before_the_last_revocation_is_still_void() {
        UUID user = UUID.randomUUID();
        long moment = System.currentTimeMillis();
        redis.opsForValue().set("trusted_devices_revoked_at:" + user, String.valueOf(moment));
        TrustedDeviceData device = device(hash(), moment - 1);
        store.register(user, device, 5);

        assertThat(store.rotate(user, device.tokenHash(), hash(), "Windows", 5)).isInstanceOf(Rotation.Unknown.class);
        assertThat(store.find(user, device.id())).isEmpty();
    }

    @Test
    void deleting_a_device_removes_it_once() {
        UUID user = UUID.randomUUID();
        TrustedDeviceData device = register(user, 5);

        assertThat(store.delete(user, device.id())).isTrue();
        assertThat(store.delete(user, device.id())).isFalse();
        assertThat(store.rotate(user, device.tokenHash(), hash(), "Windows", 5)).isInstanceOf(Rotation.Unknown.class);
    }

    @Test
    void renaming_keeps_the_lifetime_the_ranking_and_the_token_working() {
        UUID user = UUID.randomUUID();
        long now = System.currentTimeMillis();
        TrustedDeviceData older = device(hash(), now - 2000);
        TrustedDeviceData newer = device(hash(), now - 1000);
        store.register(user, older, 5);
        store.register(user, newer, 5);
        String key = "trusted_device:" + user + ":" + older.id();
        redis.expire(key, 3, TimeUnit.DAYS);

        assertThat(store.rename(user, older.id(), "Notebook")).hasValueSatisfying(renamed -> {
            assertThat(renamed.name()).isEqualTo("Notebook");
            assertThat(renamed.id()).isEqualTo(older.id());
            assertThat(renamed.tokenHash()).isEqualTo(older.tokenHash());
        });

        assertThat(store.find(user, older.id()).orElseThrow().name()).isEqualTo("Notebook");
        assertThat(redis.getExpire(key, TimeUnit.DAYS)).isBetween(2L, 3L);
        assertThat(store.list(user)).extracting(TrustedDeviceData::id).containsExactly(newer.id(), older.id());
        assertThat(store.rotate(user, older.tokenHash(), hash(), "Windows", 5)).isInstanceOf(Rotation.Rotated.class);
        assertThat(store.find(user, older.id()).orElseThrow().name()).isEqualTo("Notebook");
        assertThat(store.rename(user, older.id(), null)).hasValueSatisfying(cleared ->
                assertThat(cleared.name()).isNull());
        assertThat(store.find(user, older.id()).orElseThrow().name()).isNull();
    }

    @Test
    void renaming_a_missing_or_foreign_device_changes_nothing() {
        UUID owner = UUID.randomUUID();
        TrustedDeviceData device = register(owner, 5);

        assertThat(store.rename(UUID.randomUUID(), device.id(), "x")).isEmpty();
        assertThat(store.rename(owner, UUID.randomUUID().toString(), "x")).isEmpty();
        assertThat(store.find(owner, device.id()).orElseThrow().name()).isNull();
    }

    @Test
    void undoing_a_rotation_puts_the_previous_token_back() {
        UUID user = UUID.randomUUID();
        TrustedDeviceData device = register(user, 5);
        String next = hash();
        Rotation.Rotated rotated = (Rotation.Rotated) store.rotate(user, device.tokenHash(), next, "Windows", 5);

        store.undoRotate(user, rotated);

        assertThat(store.find(user, device.id()).orElseThrow().tokenHash()).isEqualTo(device.tokenHash());
        assertThat(store.rotate(user, device.tokenHash(), hash(), "Windows", 5)).isInstanceOf(Rotation.Rotated.class);
    }

    @Test
    void undoing_a_rotation_after_a_revocation_does_not_bring_the_device_back() {
        UUID user = UUID.randomUUID();
        TrustedDeviceData device = register(user, 5);
        Rotation.Rotated rotated = (Rotation.Rotated) store.rotate(user, device.tokenHash(), hash(), "Windows", 5);
        store.revokeAll(user);

        store.undoRotate(user, rotated);

        assertThat(store.find(user, device.id())).isEmpty();
    }

    @Test
    void two_simultaneous_logins_with_the_same_token_rotate_exactly_once() throws Exception {
        UUID user = UUID.randomUUID();
        TrustedDeviceData device = register(user, 5);
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<Rotation>> tasks = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                tasks.add(() -> store.rotate(user, device.tokenHash(), hash(), "Windows", 5));
            }
            List<Rotation> results = new ArrayList<>();
            for (Future<Rotation> future : pool.invokeAll(tasks)) {
                results.add(future.get());
            }

            assertThat(results.stream().filter(Rotation.Rotated.class::isInstance)).hasSize(1);
            assertThat(results.stream().filter(Rotation.GraceReplay.class::isInstance)).hasSize(threads - 1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void the_listing_is_ordered_by_last_use_and_clean_of_expired_members() {
        UUID user = UUID.randomUUID();
        long now = Instant.now().toEpochMilli();
        TrustedDeviceData older = device(hash(), now - 2000);
        TrustedDeviceData newer = device(hash(), now - 1000);
        store.register(user, older, 5);
        store.register(user, newer, 5);
        redis.delete("trusted_device:" + user + ":" + older.id());

        assertThat(store.list(user)).containsExactly(newer);
    }
}
