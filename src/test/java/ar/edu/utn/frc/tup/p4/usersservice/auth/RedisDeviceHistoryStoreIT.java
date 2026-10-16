package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.DeviceHistoryStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The two sides of a user-browser pair, kept in Redis under a configurable retention. */
class RedisDeviceHistoryStoreIT extends AbstractIntegrationTest {

    private static final Duration RETENTION = Duration.ofDays(30);

    @Autowired DeviceHistoryStore store;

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
