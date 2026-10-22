package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpThrottle.Bucket;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.config.RateLimitProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The lockout counters of the TOTP checks: each one counts under its own name and with
 * its own limits, so tuning one cannot loosen or tighten the other.
 */
class TotpThrottleTest {

    private static final Duration LOGIN_WINDOW = Duration.ofMinutes(15);
    private static final Duration MANAGE_WINDOW = Duration.ofMinutes(5);
    private static final Duration REPLAY_WINDOW = Duration.ofMinutes(10);

    private final UUID user = UUID.randomUUID();
    private final TokenStore store = mock(TokenStore.class);
    private final RateLimitProperties rate = new RateLimitProperties(5, LOGIN_WINDOW, 3, LOGIN_WINDOW, 5,
            LOGIN_WINDOW, 3, LOGIN_WINDOW, 20, MANAGE_WINDOW, 50, REPLAY_WINDOW);
    private final TotpThrottle throttle = new TotpThrottle(store, rate);

    @Test
    void the_login_bucket_counts_with_the_login_limits() {
        when(store.checkRateLimit(anyString(), anyString(), any(), anyInt(), anyBoolean())).thenReturn(Optional.empty());

        throttle.check(user, Bucket.LOGIN);

        verify(store).checkRateLimit("totp-login", user.toString(), LOGIN_WINDOW, 5, true);
    }

    @Test
    void the_manage_bucket_counts_with_its_own_limits() {
        when(store.checkRateLimit(anyString(), anyString(), any(), anyInt(), anyBoolean())).thenReturn(Optional.empty());

        throttle.check(user, Bucket.MANAGE);

        verify(store).checkRateLimit("totp-manage", user.toString(), MANAGE_WINDOW, 20, true);
    }

    @Test
    void the_replay_bucket_counts_with_its_own_looser_limits() {
        when(store.checkRateLimit(anyString(), anyString(), any(), anyInt(), anyBoolean())).thenReturn(Optional.empty());

        throttle.check(user, Bucket.REPLAY);

        verify(store).checkRateLimit("totp-replay", user.toString(), REPLAY_WINDOW, 50, true);
    }

    @Test
    void a_lock_is_a_too_many_attempts_answer() {
        when(store.checkRateLimit(anyString(), anyString(), any(), anyInt(), anyBoolean()))
                .thenReturn(Optional.of(Duration.ofSeconds(30)));

        assertThatThrownBy(() -> throttle.check(user, Bucket.MANAGE)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getType()).isEqualTo(ErrorTypes.TOO_MANY_ATTEMPTS));
    }
}
