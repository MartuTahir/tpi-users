package ar.edu.utn.frc.tup.p4.usersservice.auth.otp;

import ar.edu.utn.frc.tup.p4.usersservice.config.OtpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;

/**
 * DEC-33 - shared OTP engine for two-factor authentication and email validation.
 */
@Service
public class OtpService {

    /** Cryptographically secure source for the digits of a generated code. */
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Exclusive upper bound for a 6-digit code (0..999999). */
    private static final int OTP_MODULUS = 1_000_000;

    /**
     * Atomically compare-and-delete the OTP (and its attempts key) so a single
     * code cannot be accepted twice under concurrent verification. Clearing
     * the budget here is safe: this only runs on a correct code.
     */
    private static final DefaultRedisScript<Long> CONSUME = new DefaultRedisScript<>(
            """
            if redis.call('GET', KEYS[1]) == ARGV[1] then
              redis.call('DEL', KEYS[1], KEYS[2])
              return 1
            end
            return 0
            """,
            Long.class);

    /**
     * Atomically INCR and set TTL on the first attempt so a crash between the
     * two commands cannot leave a counter without expiry.
     */
    private static final DefaultRedisScript<Long> INCR_WITH_TTL = new DefaultRedisScript<>(
            """
            local n = redis.call('INCR', KEYS[1])
            if n == 1 then
              redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1]))
            end
            return n
            """,
            Long.class);

    /** TTL applied to a failed-attempt counter once it starts. */
    private static final long ATTEMPTS_TTL_SECONDS = Duration.ofHours(1).toSeconds();

    /** Client for the Redis instance backing OTP codes and attempt counters. */
    private final StringRedisTemplate redis;
    /** Configured TTLs and attempt limits for OTP codes. */
    private final OtpProperties properties;

    /**
     * Wires the Redis client and the configured OTP limits.
     * @param redisTemplate client used to store codes and attempt counters
     * @param otpProperties configured TTLs and attempt limits
     */
    public OtpService(StringRedisTemplate redisTemplate, OtpProperties otpProperties) {
        this.redis = redisTemplate;
        this.properties = otpProperties;
    }

    /**
     * Generates a code without touching the attempt budget: resetting it here
     * would let an attacker retry the second factor without limit, by simply
     * requesting a new code after each failed guess.
     * @param key Redis key the code is stored under
     * @param ttl how long the generated code stays valid
     * @return the freshly generated 6-digit code
     * @throws IllegalArgumentException if the code would outlive its counter
     */
    public String generate(String key, Duration ttl) {
        // A code that outlives its attempts counter gets a fresh budget when
        // the counter expires in Redis, while the same code is still valid.
        if (ttl.toSeconds() > ATTEMPTS_TTL_SECONDS) {
            throw new IllegalArgumentException(
                    "OTP TTL must not exceed the attempts counter TTL.");
        }
        String code = String.format("%06d", RANDOM.nextInt(OTP_MODULUS));
        redis.opsForValue().set(key, code, ttl);
        return code;
    }

    /**
     * Returns the same error for wrong, expired, and unknown codes.
     * @param key Redis key the code was stored under
     * @param code the code supplied by the caller to verify
     */
    public void verify(String key, String code) {
        Long consumed = redis.execute(CONSUME, List.of(key, attemptsKey(key)), code);
        if (consumed != null && consumed == 1L) {
            return;
        }

        if (!Boolean.TRUE.equals(redis.hasKey(key))) {
            throw ApiException.invalidCode();
        }

        Long attempts = redis.execute(
                INCR_WITH_TTL,
                List.of(attemptsKey(key)),
                String.valueOf(ATTEMPTS_TTL_SECONDS));
        if (attempts != null && attempts >= properties.maxAttempts()) {
            // Only the code is deleted. The attempts counter (and its TTL) must
            // survive: deleting it here let a caller "reset" the exhausted
            // budget just by requesting a new code, undoing generate()'s own
            // guarantee that a fresh code never restores the attempt budget.
            redis.delete(key);
        }
        throw ApiException.invalidCode();
    }

    private String attemptsKey(String key) {
        return key + ":intentos";
    }
}
