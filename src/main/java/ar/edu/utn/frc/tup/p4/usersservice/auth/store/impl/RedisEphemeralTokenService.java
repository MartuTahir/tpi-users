package ar.edu.utn.frc.tup.p4.usersservice.auth.store.impl;

import ar.edu.utn.frc.tup.p4.usersservice.auth.otp.OtpService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecondFactorProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;

/**
 * The boundary lives in {@code auth/}, so delegating to {@code TokenStore} and
 * {@code SecondFactorProvider} from here crosses nothing: both are
 * {@code auth/} talking to {@code auth/}. That is the whole point — it keeps
 * those two out of {@code users/}, where SPEC §5.3 rule U4 forbids them.
 */
@Component
public class RedisEphemeralTokenService implements EphemeralTokenService {

    /**
     * INCR followed by EXPIRE only when the counter was created: a crash
     * between the two commands cannot leave a counter without expiry. Same
     * shape as {@code OtpService.INCR_WITH_TTL}.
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

    /**
     * DECR only when the counter exists and is positive: a counter that expired
     * in between is not recreated (DECR on a missing key would leave a -1 with
     * no expiry), and a non-numeric value is left untouched. DECR keeps the TTL.
     */
    private static final DefaultRedisScript<Long> DECR_IF_POSITIVE = new DefaultRedisScript<>(
            """
            local n = tonumber(redis.call('GET', KEYS[1]))
            if n == nil or n <= 0 then
              return -1
            end
            return redis.call('DECR', KEYS[1])
            """,
            Long.class);

    /**
     * Compare-and-set that never resurrects a deleted entry and never moves
     * its expiry: GET and SET run in one script, and KEEPTTL keeps the TTL the
     * key already had (a plain SET would drop it or re-apply a stale one).
     */
    private static final DefaultRedisScript<Long> REPLACE_IF_UNCHANGED = new DefaultRedisScript<>(
            """
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then
              return 0
            end
            redis.call('SET', KEYS[1], ARGV[2], 'KEEPTTL')
            return 1
            """,
            Long.class);

    /** Redis-backed storage for ephemeral values and counters. */
    private final StringRedisTemplate redis;

    /** Store for sessions and usage counters. */
    private final TokenStore tokens;

    /** Verifier for second-factor codes. */
    private final SecondFactorProvider secondFactor;

    /** Shared six-digit code engine. Reached from users only through this adapter. */
    private final OtpService otp;

    /**
     * Creates the adapter over the {@code auth/} stores.
     *
     * @param redisTemplate the Redis template for ephemeral values
     * @param tokenStore the store for sessions and usage counters
     * @param secondFactorProvider the second-factor verification provider
     * @param otpService the shared one-time-code engine
     */
    @SuppressWarnings("PMD.CommentSize")
    public RedisEphemeralTokenService(StringRedisTemplate redisTemplate, TokenStore tokenStore,
                                      SecondFactorProvider secondFactorProvider, OtpService otpService) {
        this.redis = redisTemplate;
        this.tokens = tokenStore;
        this.secondFactor = secondFactorProvider;
        this.otp = otpService;
    }

    /**
     * Stores a value under the key with a time-to-live.
     *
     * @param key the Redis key
     * @param value the value to store
     * @param ttl the time-to-live of the entry
     */
    @Override
    public void save(String key, String value, Duration ttl) {
        redis.opsForValue().set(key, value, ttl);
    }

    /**
     * Reads and deletes the value under the key, atomically.
     *
     * @param key the Redis key
     * @return the stored value, or an empty {@code Optional} when it is gone
     */
    @Override
    public Optional<String> consume(String key) {
        return Optional.ofNullable(redis.opsForValue().getAndDelete(key));
    }

    /**
     * Reads the value under the key without deleting it.
     *
     * @param key the Redis key
     * @return the stored value, or an empty {@code Optional} when it is absent
     */
    @Override
    public Optional<String> find(String key) {
        return Optional.ofNullable(redis.opsForValue().get(key));
    }

    /**
     * Replaces the value only while it is unchanged, keeping its TTL.
     *
     * @param key the Redis key
     * @param expected the value the caller read
     * @param value the new value
     * @return whether the value was replaced
     */
    @SuppressWarnings("PMD.CommentSize") // Three @param entries push past the cap.
    @Override
    public boolean replaceIfUnchanged(String key, String expected, String value) {
        Long replaced = redis.execute(REPLACE_IF_UNCHANGED, List.of(key), expected, value);
        return replaced != null && replaced == 1L;
    }

    /**
     * Verifies the second factor of the given user.
     *
     * @param userId the user proving the second factor
     * @param code the code supplied by the user
     */
    @Override
    public void verifySecondFactor(UUID userId, String code) {
        secondFactor.verify(userId, code);
    }

    /**
     * Deletes all sessions of the given user.
     *
     * @param userId the user whose sessions are deleted
     */
    @Override
    public void deleteSession(UUID userId) {
        tokens.deleteSession(userId);
    }

    /**
     * Progressive-lockout rate limit, delegated to TokenStore.
     * @param bucket the counter namespace
     * @param key the value being limited
     * @param window the counting window
     * @param max attempts allowed within {@code window} before locking
     * @return empty when allowed, or the lock's remaining time
     */
    @Override
    public Optional<Duration> checkRateLimit(String bucket, String key, Duration window, int max) {
        return tokens.checkRateLimit(bucket, key, window, max, false);
    }

    /**
     * Atomically increments a counter, applying its TTL on first increment.
     *
     * @param key the counter key
     * @param ttl the time-to-live applied when the counter is created
     * @return the counter value AFTER this increment
     */
    @Override
    public long increment(String key, Duration ttl) {
        Long value = redis.execute(INCR_WITH_TTL, List.of(key), String.valueOf(ttl.toSeconds()));
        if (value == null) {
            throw new IllegalStateException("INCR returned no value for " + key);
        }
        return value;
    }

    /**
     * Atomically decrements an existing positive counter, keeping its TTL.
     *
     * @param key the counter key
     * @return the value AFTER this decrement, or -1 when nothing was decremented
     */
    @Override
    public long decrement(String key) {
        Long value = redis.execute(DECR_IF_POSITIVE, List.of(key));
        if (value == null) {
            throw new IllegalStateException("DECR returned no value for " + key);
        }
        return value;
    }

    /**
     * Deletes a value, if present.
     *
     * @param key the storage key
     */
    @Override
    public void delete(String key) {
        redis.delete(key);
    }

    /**
     * Adds a member to a set and (re)applies the set's TTL.
     *
     * @param key the set key
     * @param member the member to add
     * @param ttl the time-to-live to apply to the set
     */
    @Override
    public void addToSet(String key, String member, Duration ttl) {
        redis.opsForSet().add(key, member);
        redis.expire(key, ttl);
    }

    /**
     * Reads the members of a set.
     *
     * @param key the set key
     * @return the members, never {@code null}
     */
    @Override
    public Set<String> members(String key) {
        Set<String> members = redis.opsForSet().members(key);
        return members == null ? Set.of() : members;
    }

    /**
     * Removes a member from a set, if present.
     *
     * @param key the set key
     * @param member the member to remove
     */
    @Override
    public void removeFromSet(String key, String member) {
        redis.opsForSet().remove(key, member);
    }

    /**
     * Generates a code without resetting its attempt counter.
     *
     * @param key the Redis key the code is stored under
     * @param ttl how long the code stays valid
     * @return the generated code
     */
    @Override
    public String generateOneTimeCode(String key, Duration ttl) {
        return otp.generate(key, ttl);
    }

    /**
     * Verifies and consumes a code through the shared OTP engine.
     *
     * @param key the Redis key the code was stored under
     * @param code the code supplied by the caller
     */
    @Override
    public void verifyOneTimeCode(String key, String code) {
        otp.verify(key, code);
    }
}
