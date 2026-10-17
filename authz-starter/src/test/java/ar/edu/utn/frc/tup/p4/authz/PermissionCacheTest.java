package ar.edu.utn.frc.tup.p4.authz;

import static ar.edu.utn.frc.tup.p4.authz.TestFixtures.*;
import static org.assertj.core.api.Assertions.*;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PermissionCacheTest {
    final MutableClock clock = new MutableClock();
    final AuthzProperties properties = new AuthzProperties();
    final AtomicBoolean down = new AtomicBoolean();
    final AtomicInteger calls = new AtomicInteger();
    final PermissionSource source = user -> {
        calls.incrementAndGet();
        if (down.get()) { throw new UsersUnavailableException(); }
        return snapshot(user);
    };
    final PermissionCache cache = new PermissionCache(source, clock, properties.getCache());

    @Test void firstReadCachesThenRefreshesAtExactTtl() {
        assertThat(cache.get(USER).source()).isEqualTo("users");
        clock.advance(Duration.ofSeconds(60).minusNanos(1));
        assertThat(cache.get(USER).source()).isEqualTo("cache");
        assertThat(calls).hasValue(1);
        clock.advance(Duration.ofNanos(1));
        assertThat(cache.get(USER).source()).isEqualTo("users");
        assertThat(calls).hasValue(2);
    }

    @Test void aSensitiveOperationNeverUsesTheStaleGraceButFreshEntriesStillServe() {
        assertThat(cache.get(USER, false).source()).isEqualTo("users");
        clock.advance(Duration.ofSeconds(30));
        down.set(true);
        assertThat(cache.get(USER, false).source()).isEqualTo("cache");
        clock.advance(Duration.ofSeconds(31));
        var sensitive = cache.get(USER, false);
        assertThat(sensitive.available()).isFalse();
        assertThat(sensitive.reasonCode()).isEqualTo("sensitive_users_unavailable");
        assertThat(cache.get(USER, true).source()).isEqualTo("stale_cache");
    }

    @Test void unavailableWithoutCacheDenies() {
        down.set(true);
        var lookup = cache.get(USER);
        assertThat(lookup.available()).isFalse();
        assertThat(lookup.source()).isEqualTo("deny_no_source");
        assertThat(lookup.reasonCode()).isEqualTo("users_unavailable");
    }

    @Test void staleFallbackStopsAtExactGraceBoundaryAndRecovers() {
        cache.get(USER);
        down.set(true);
        clock.advance(Duration.ofSeconds(60));
        assertThat(cache.get(USER).source()).isEqualTo("stale_cache");
        clock.advance(Duration.ofSeconds(300).minusNanos(1));
        assertThat(cache.get(USER).source()).isEqualTo("stale_cache");
        clock.advance(Duration.ofNanos(1));
        assertThat(cache.get(USER).reasonCode()).isEqualTo("cache_expired");
        assertThat(cache.get(USER).available()).isFalse();
        clock.advance(Duration.ofHours(1));
        assertThat(cache.get(USER).available()).isFalse();
        down.set(false);
        assertThat(cache.get(USER).source()).isEqualTo("users");
    }

    @Test void zeroGraceNeverUsesExpiredEntry() {
        properties.getCache().setStaleGrace(Duration.ZERO);
        cache.get(USER);
        down.set(true);
        clock.advance(Duration.ofSeconds(60));
        assertThat(cache.get(USER).reasonCode()).isEqualTo("cache_expired");
    }

    @Test void mismatchedResponseCannotAuthorize() {
        var invalid = new PermissionCache(user -> snapshot(OTHER_USER), clock, properties.getCache());
        assertThat(invalid.get(USER).available()).isFalse();
    }

    @Test void definitiveRejectionDiscardsCachedPermissionsBeforeAnOutage() {
        var rejected = new AtomicBoolean();
        var unavailable = new AtomicBoolean();
        var guarded = new PermissionCache(user -> {
            if (unavailable.get()) { throw new UsersUnavailableException(); }
            if (rejected.get()) { throw new PermissionSourceRejectedException(); }
            return snapshot(user);
        }, clock, properties.getCache());
        guarded.get(USER);
        clock.advance(Duration.ofSeconds(60));
        rejected.set(true);
        assertThat(guarded.get(USER).reasonCode()).isEqualTo("permission_source_rejected");
        unavailable.set(true);
        assertThat(guarded.get(USER).available()).isFalse();
    }

    @Test void lruCapacityIsBounded() {
        properties.getCache().setMaxEntries(1);
        cache.get(USER);
        cache.get(OTHER_USER);
        assertThat(cache.size()).isEqualTo(1);
        assertThat(cache.get(USER).source()).isEqualTo("users");
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void invalidationFencesInFlightResponse(boolean all) throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var race = new PermissionCache(user -> {
            started.countDown();
            await(release);
            return snapshot(user);
        }, clock, properties.getCache());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var future = executor.submit(() -> race.get(USER));
            try {
                assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                if (all) { race.invalidateAll(); } else { race.invalidate(USER); }
            } finally { release.countDown(); }
            assertThat(future.get(5, TimeUnit.SECONDS).reasonCode()).isEqualTo("cache_invalidated");
            assertThat(race.size()).isZero();
            assertThat(race.get(USER).source()).isEqualTo("users");
        }
    }

    @Test void sameUserLoadsOnceWhileOtherUsersDoNotBlock() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var loads = new AtomicInteger();
        var concurrent = new PermissionCache(user -> {
            loads.incrementAndGet();
            if (user.equals(USER)) { started.countDown(); await(release); }
            return snapshot(user);
        }, clock, properties.getCache());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<PermissionCache.Lookup>> futures = new ArrayList<>();
            for (int index = 0; index < 32; index++) { futures.add(executor.submit(() -> concurrent.get(USER))); }
            try {
                assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(executor.submit(() -> concurrent.get(OTHER_USER)).get(5, TimeUnit.SECONDS).available()).isTrue();
            } finally { release.countDown(); }
            for (var future : futures) { assertThat(future.get(5, TimeUnit.SECONDS).available()).isTrue(); }
            assertThat(loads).hasValue(2);
        }
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void oldResponseFinishingAfterNewVersionCannotReplaceIt(boolean all) throws Exception {
        var oldStarted = new CountDownLatch(1);
        var newStarted = new CountDownLatch(1);
        var releaseOld = new CountDownLatch(1);
        var releaseNew = new CountDownLatch(1);
        var loads = new AtomicInteger();
        var race = new PermissionCache(user -> {
            int call = loads.incrementAndGet();
            if (call == 1) {
                oldStarted.countDown();
                await(releaseOld);
                return new PermissionSnapshot(user, ORG, 17, java.util.Set.of(PERMISSION));
            }
            newStarted.countDown();
            await(releaseNew);
            return new PermissionSnapshot(user, ORG, 18, java.util.Set.of());
        }, clock, properties.getCache());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var old = executor.submit(() -> race.get(USER));
            try {
                assertThat(oldStarted.await(5, TimeUnit.SECONDS)).isTrue();
                if (all) { race.invalidateAll(); } else { race.invalidate(USER); }
                var fresh = executor.submit(() -> race.get(USER));
                assertThat(newStarted.await(5, TimeUnit.SECONDS)).isTrue();
                releaseNew.countDown();
                assertThat(fresh.get(5, TimeUnit.SECONDS).snapshot().version()).isEqualTo(18);
                assertThat(old.isDone()).isFalse();
                releaseOld.countDown();
                var discarded = old.get(5, TimeUnit.SECONDS);
                assertThat(discarded.available()).isFalse();
                assertThat(discarded.reasonCode()).isEqualTo("cache_invalidated");
                var retained = race.get(USER);
                assertThat(retained.source()).isEqualTo("cache");
                assertThat(retained.snapshot().version()).isEqualTo(18);
                assertThat(retained.snapshot().permissions()).isEmpty();
                assertThat(loads).hasValue(2);
            } finally { releaseNew.countDown(); releaseOld.countDown(); }
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) { throw new IllegalStateException("Test timed out"); }
        } catch (InterruptedException exception) { Thread.currentThread().interrupt(); throw new IllegalStateException(exception); }
    }
}
