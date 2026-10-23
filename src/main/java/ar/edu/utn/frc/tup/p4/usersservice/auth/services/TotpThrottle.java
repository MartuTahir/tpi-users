package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.config.RateLimitProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

/**
 * The lockout of the TOTP checks. There are three counters per user and each has
 * a name here, so a check cannot count in, or clear, the wrong one: the login
 * and the signed-in operations must not lock each other out, and the replay
 * check has a looser one of its own.
 */
@Component
public class TotpThrottle {

    /** The counters. */
    public enum Bucket {
        /** The login and step-up checks, which need no session. */
        LOGIN("totp-login"),
        /** The signed-in operations on the enrolment. */
        MANAGE("totp-manage"),
        /** The replay check of a six-digit code. */
        REPLAY("totp-replay");

        /** The key the counter is stored under. */
        private final String key;

        Bucket(String name) {
            this.key = name;
        }
    }

    /** Lockout counter. */
    private final TokenStore store;

    /** Lockout limits: each bucket has its own. */
    private final RateLimitProperties rate;

    /**
     * Wires the lockout.
     *
     * @param tokenStore lockout counter
     * @param rateLimitProperties lockout limits
     */
    public TotpThrottle(TokenStore tokenStore, RateLimitProperties rateLimitProperties) {
        this.store = tokenStore;
        this.rate = rateLimitProperties;
    }

    /**
     * Counts an attempt and refuses it when the user is locked.
     *
     * @param userId the user being checked
     * @param bucket the counter that applies
     * @throws ApiException {@code too-many-attempts} while the lock lasts
     */
    public void check(UUID userId, Bucket bucket) {
        Duration window = switch (bucket) {
            case LOGIN -> rate.loginWindow();
            case MANAGE -> rate.manageWindow();
            case REPLAY -> rate.replayWindow();
        };
        int max = switch (bucket) {
            case LOGIN -> rate.loginMaxFailures();
            case MANAGE -> rate.manageMaxFailures();
            case REPLAY -> rate.replayMaxAttempts();
        };
        store.checkRateLimit(bucket.key, userId.toString(), window, max, true)
                .ifPresent(remaining -> {
                    throw ApiException.tooManyAttempts(remaining);
                });
    }

    /**
     * Forgets the failures of a user after a success.
     *
     * @param userId the user
     * @param bucket the counter that applies
     */
    public void clear(UUID userId, Bucket bucket) {
        store.clearRateLimit(bucket.key, userId.toString());
    }
}
