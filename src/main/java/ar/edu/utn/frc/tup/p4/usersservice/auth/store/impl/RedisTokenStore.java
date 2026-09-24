package ar.edu.utn.frc.tup.p4.usersservice.auth.store.impl;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Redis-backed implementation of the {@link TokenStore} interface.
 * Subclasses may extend this store to customize token persistence
 * and rate limiting.
 */
@Component
public class RedisTokenStore implements TokenStore {

    /** Expiration duration in days for revoked token family tracking. */
    private static final long REVOKED_FAMILY_TTL_DAYS = 7L;

    /** Redis key prefix for active sessions. */
    private static final String SESSION_PREFIX = "session:";

    /** Redis key prefix for refresh tokens. */
    private static final String REFRESH_PREFIX = "refresh:";

    /** Redis key prefix for revoked refresh token families. */
    private static final String REVOKED_FAMILY_PREFIX = "refresh:familia-revocada:";

    // Must NOT start with "refresh:": that namespace is read as RefreshData JSON,
    // so a jti crafted as "rotado:<x>" would land on a marker and answer 500.
    /** Redis key prefix for the markers left by rotated refresh tokens. */
    private static final String ROTATED_PREFIX = "rotado:refresh:";

    /** Script reply prefix: the token was consumed by this call. */
    private static final char ROTATED_REPLY = 'R';

    /** Redis key prefix for tracking login failures. */
    private static final String LOGIN_FAILURE_PREFIX = "ratelimit:login:";

    /** Redis key prefix for general rate limiting counters. */
    private static final String RATE_LIMIT_PREFIX = "ratelimit:";

    /**
     * Atomically INCR and set TTL on the first failure so a crash between the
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

    /**
     * Consumes a refresh token in one atomic step: read it, delete it and leave
     * the rotated marker. Replies "R" + json when consumed, "U" + familyId when
     * the marker already existed, and nil when the token is unknown.
     */
    private static final DefaultRedisScript<String> ROTATE_REFRESH = new DefaultRedisScript<>(
            """
            local raw = redis.call('GET', KEYS[1])
            if raw then
              redis.call('DEL', KEYS[1])
              local family = cjson.decode(raw)['familyId']
              redis.call('SET', KEYS[2], family, 'EX', tonumber(ARGV[1]))
              return 'R' .. raw
            end
            local family = redis.call('GET', KEYS[2])
            if family then
              return 'U' .. family
            end
            return false
            """,
            String.class);

    /** Redis template for string operations. */
    private final StringRedisTemplate redis;

    /** JSON object mapper for serializing refresh token metadata. */
    private final ObjectMapper mapper;

    /**
     * Constructs a new RedisTokenStore.
     *
     * @param redisTemplate the Redis template for string operations
     * @param objectMapper the Jackson mapper for serializing token payloads
     */
    public RedisTokenStore(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redis = redisTemplate;
        this.mapper = objectMapper;
    }

    /**
     * Saves an active session id associated with the user id and expiry.
     * Subclasses may override this method to customize session storage.
     *
     * @param userId user identifier
     * @param sid session identifier
     * @param ttl session duration before expiry
     */
    @Override
    public void saveSession(UUID userId, String sid, Duration ttl) {
        redis.opsForValue().set(SESSION_PREFIX + userId, sid, ttl);
    }

    /**
     * Updates the TTL of an existing session without modifying its identifier.
     * Subclasses may override this method to customize session touch logic.
     *
     * @param userId user identifier
     * @param ttl duration to set for session expiry
     */
    @Override
    public void touchSession(UUID userId, Duration ttl) {
        // EXPIRE, not SET: the sid must not change here (DEC-22). On a key that
        // is already gone this is a no-op, which is the correct outcome — a
        // session that expired is not resurrected by using its refresh token.
        redis.expire(SESSION_PREFIX + userId, ttl);
    }

    /**
     * Retrieves the current session id for a user, if present.
     * Subclasses may override this method to customize session lookup.
     *
     * @param userId user identifier
     * @return optional containing the active session id, or empty
     */
    @Override
    public Optional<String> findSessionId(UUID userId) {
        return Optional.ofNullable(redis.opsForValue().get(SESSION_PREFIX + userId));
    }

    /**
     * Deletes the session associated with the specified user id.
     * Subclasses may override this method to customize session removal.
     *
     * @param userId user identifier
     */
    @Override
    public void deleteSession(UUID userId) {
        redis.delete(SESSION_PREFIX + userId);
    }

    /**
     * Stores refresh token metadata indexed by its unique token id.
     * Subclasses may override this method to customize refresh token storage.
     *
     * @param jti token identifier
     * @param data refresh token metadata payload
     * @param ttl token time-to-live
     */
    @Override
    public void saveRefresh(String jti, RefreshData data, Duration ttl) {
        redis.opsForValue().set(REFRESH_PREFIX + jti, write(data), ttl);
    }

    /**
     * Retrieves refresh token metadata for the given token identifier.
     * Subclasses may override this method to customize refresh token retrieval.
     *
     * @param jti token identifier
     * @return optional containing the refresh data, or empty
     */
    @Override
    public Optional<RefreshData> refresh(String jti) {
        return Optional.ofNullable(redis.opsForValue().get(REFRESH_PREFIX + jti))
                .map(this::read);
    }

    /**
     * Revokes a specific refresh token by deleting its stored record.
     * Subclasses may override this method to customize revocation.
     *
     * @param jti token identifier to revoke
     */
    @Override
    public void revokeRefresh(String jti) {
        redis.delete(REFRESH_PREFIX + jti);
    }

    /**
     * Atomically consumes a refresh token so only one caller can rotate it.
     *
     * @param jti token identifier
     * @param markerTtl how long the rotated marker is kept
     * @return whether the token was rotated, replayed or is unknown
     */
    @Override
    public RotationResult rotateRefresh(String jti, Duration markerTtl) {
        String reply = redis.execute(
                ROTATE_REFRESH,
                List.of(REFRESH_PREFIX + jti, ROTATED_PREFIX + jti),
                String.valueOf(markerTtl.toSeconds()));
        if (reply == null || reply.isEmpty()) {
            return new RotationResult.Unknown();
        }
        String payload = reply.substring(1);
        return reply.charAt(0) == ROTATED_REPLY
                ? new RotationResult.Rotated(read(payload))
                : new RotationResult.Reused(payload);
    }

    /**
     * Marks an entire refresh token family as revoked for a week.
     * Subclasses may override this method to customize family revocation.
     *
     * @param familyId token family identifier
     */
    @Override
    public void revokeFamily(String familyId) {
        redis.opsForValue().set(
                REVOKED_FAMILY_PREFIX + familyId,
                "1",
                Duration.ofDays(REVOKED_FAMILY_TTL_DAYS));
    }

    /**
     * Checks if a refresh token family has been marked as revoked.
     * Subclasses may override this method to customize family checks.
     *
     * @param familyId token family identifier
     * @return {@code true} if revoked, {@code false} otherwise
     */
    @Override
    public boolean isFamilyRevoked(String familyId) {
        return Boolean.TRUE.equals(redis.hasKey(REVOKED_FAMILY_PREFIX + familyId));
    }

    /**
     * Increments the login failure count for a key within a sliding window.
     * Subclasses may override this method to customize failure counting.
     *
     * @param key tracking identifier, usually an email address
     * @param window duration window for failure counting
     * @return number of failures recorded within the window
     */
    @Override
    public int incrementFailures(String key, Duration window) {
        Long failures = redis.execute(
                INCR_WITH_TTL,
                List.of(LOGIN_FAILURE_PREFIX + key),
                String.valueOf(window.toSeconds()));
        return failures == null ? 0 : failures.intValue();
    }

    /**
     * Clears all recorded login failures for the specified key.
     * Subclasses may override this method to customize failure clearing.
     *
     * @param key tracking identifier to reset
     */
    @Override
    public void clearFailures(String key) {
        redis.delete(LOGIN_FAILURE_PREFIX + key);
    }

    /**
     * Atomically increments usage counter in bucket within time window.
     * @param bucket namespace bucket identifier
     * @param key specific rate limit key
     * @param window expiration window duration
     * @return updated counter value
     */
    @Override
    public int incrementUsage(String bucket, String key, Duration window) {
        Long usage = redis.execute(
                INCR_WITH_TTL,
                List.of(RATE_LIMIT_PREFIX + bucket + ":" + key),
                String.valueOf(window.toSeconds()));
        return usage == null ? 0 : usage.intValue();
    }

    private String write(RefreshData data) {
        try {
            return mapper.writeValueAsString(data);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private RefreshData read(String json) {
        try {
            return mapper.readValue(json, RefreshData.class);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
