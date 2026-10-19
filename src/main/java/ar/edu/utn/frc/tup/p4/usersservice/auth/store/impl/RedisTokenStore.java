package ar.edu.utn.frc.tup.p4.usersservice.auth.store.impl;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TrustedDeviceStore;
import ar.edu.utn.frc.tup.p4.usersservice.config.LockoutProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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

    /** Redis key prefix for each user's active-session index. */
    private static final String SESSION_INDEX_PREFIX = "sessions:";

    /** Redis key prefix for refresh tokens. */
    private static final String REFRESH_PREFIX = "refresh:";

    /** Redis key prefix for revoked refresh token families. */
    private static final String REVOKED_FAMILY_PREFIX = "refresh:familia-revocada:";

    // Must NOT start with "refresh:": that namespace is read as RefreshData JSON,
    // so a jti crafted as "rotado:<x>" would land on a marker and answer 500.
    /** Redis key prefix for the markers left by rotated refresh tokens. */
    private static final String ROTATED_PREFIX = "rotado:refresh:";

    /** Atomically writes a session record and its per-user index entry. */
    private static final DefaultRedisScript<Long> SAVE_SESSION = new DefaultRedisScript<>(
            """
            redis.call('SET', KEYS[1], ARGV[1], 'PX', tonumber(ARGV[2]))
            redis.call('ZADD', KEYS[2], tonumber(ARGV[3]), ARGV[4])
            redis.call('PEXPIRE', KEYS[2], tonumber(ARGV[2]))
            return 1
            """,
            Long.class);

    /** Touches a session without recreating it after a concurrent deletion. */
    private static final DefaultRedisScript<Long> TOUCH_SESSION = new DefaultRedisScript<>(
            """
            local current = redis.call('EXISTS', KEYS[1])
            if current == 1 then
              redis.call('SET', KEYS[1], ARGV[1], 'PX', tonumber(ARGV[2]))
              redis.call('ZADD', KEYS[3], tonumber(ARGV[3]), ARGV[4])
              redis.call('PEXPIRE', KEYS[3], tonumber(ARGV[2]))
              return 1
            end
            local legacy = redis.call('GET', KEYS[2])
            if legacy and legacy == ARGV[4] then
              redis.call('SET', KEYS[1], ARGV[1], 'PX', tonumber(ARGV[2]))
              redis.call('ZADD', KEYS[3], tonumber(ARGV[3]), ARGV[4])
              redis.call('PEXPIRE', KEYS[3], tonumber(ARGV[2]))
              redis.call('DEL', KEYS[2])
              return 1
            end
            return 0
            """,
            Long.class);

    /** Deletes a session, its legacy equivalent and its index member atomically. */
    private static final DefaultRedisScript<Long> DELETE_SESSION = new DefaultRedisScript<>(
            """
            redis.call('DEL', KEYS[1])
            local legacy = redis.call('GET', KEYS[2])
            if legacy and legacy == ARGV[1] then
              redis.call('DEL', KEYS[2])
            end
            redis.call('ZREM', KEYS[3], ARGV[1])
            return 1
            """,
            Long.class);

    /** Script reply prefix: the token was consumed by this call. */
    private static final char ROTATED_REPLY = 'R';

    /** Redis key prefix for rate-limit counters. */
    private static final String RATE_LIMIT_PREFIX = "ratelimit:";

    /** Redis key prefix for progressive-lockout locks. */
    private static final String LOCK_PREFIX = "ratelimit:lock:";

    /** Redis key prefix for progressive-lockout strike counts. */
    private static final String STRIKES_PREFIX = "ratelimit:strikes:";

    /** Milliseconds in a second, used to ceil a lock's remaining time. */
    private static final long MILLIS_PER_SECOND = 1000L;

    /**
     * Checks the lock, then counts this attempt, striking and re-locking
     * (doubled, capped) on overflow. KEYS: 1=lock 2=counter 3=strikes.
     * ARGV: 1=window(s) 2=max 3=base(ms) 4=cap(ms) 5=strike-ttl(s)
     * 6=reset-on-lock ('1' deletes the counter when locking).
     * Returns 0 when allowed, else the running or newly set lock in ms.
     */
    private static final DefaultRedisScript<Long> CHECK_RATE_LIMIT = new DefaultRedisScript<>(
            """
            local remaining = redis.call('PTTL', KEYS[1])
            if remaining and remaining > 0 then
              return remaining
            end

            local n = redis.call('INCR', KEYS[2])
            if n == 1 then
              redis.call('EXPIRE', KEYS[2], tonumber(ARGV[1]))
            end
            if n <= tonumber(ARGV[2]) then
              return 0
            end

            local strikes = redis.call('INCR', KEYS[3])
            -- Sliding: every strike renews the TTL, so strikes are only
            -- forgotten after strike-ttl with NO further offense.
            redis.call('EXPIRE', KEYS[3], tonumber(ARGV[5]))
            local base = tonumber(ARGV[3])
            local cap = tonumber(ARGV[4])
            local lockMs = base
            local i = 2
            while i <= strikes and lockMs < cap do
              lockMs = lockMs * 2
              i = i + 1
            end
            if lockMs > cap then
              lockMs = cap
            end
            redis.call('SET', KEYS[1], '1', 'PX', lockMs)
            if ARGV[6] == '1' then
              redis.call('DEL', KEYS[2])
            end
            return lockMs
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

    /** Progressive lockout durations shared by every rate-limit budget. */
    private final LockoutProperties lockout;

    /** DEC-56: trusted devices, revoked together with every session of the user. */
    private final TrustedDeviceStore trustedDevices;

    /**
     * Constructs a new RedisTokenStore.
     *
     * @param redisTemplate the Redis template for string operations
     * @param objectMapper the Jackson mapper for serializing token payloads
     * @param lockoutProperties the progressive lockout durations
     * @param trustedDeviceStore the trusted devices revoked with the sessions
     */
    public RedisTokenStore(StringRedisTemplate redisTemplate, ObjectMapper objectMapper,
                           LockoutProperties lockoutProperties, TrustedDeviceStore trustedDeviceStore) {
        this.redis = redisTemplate;
        this.mapper = objectMapper;
        this.lockout = lockoutProperties;
        this.trustedDevices = trustedDeviceStore;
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
        Instant now = Instant.now();
        saveSession(userId, new SessionData(sid, null, null, null, null, null, now, now), ttl);
    }

    /** {@inheritDoc} */
    @Override
    public void saveSession(UUID userId, SessionData session, Duration ttl) {
        redis.execute(SAVE_SESSION,
                List.of(sessionKey(userId, session.sid()), sessionIndexKey(userId)),
                write(session), String.valueOf(ttl.toMillis()),
                String.valueOf(expiresAt(ttl)), session.sid());
    }

    /**
     * Updates the TTL of an existing session without modifying its identifier.
     * Subclasses may override this method to customize session touch logic.
     *
     * @param userId user identifier
     * @param ttl duration to set for session expiry
     */
    @Override
    public void touchSession(UUID userId, String sid, Duration ttl) {
        touchSession(userId, sid, null, ttl);
    }

    /** {@inheritDoc} */
    @Override
    public void touchSession(UUID userId, String sid, String familyId, Duration ttl) {
        if (sid == null || sid.isBlank()) {
            return;
        }
        findSession(userId, sid).ifPresent(session -> {
            String effectiveFamily = familyId == null ? session.familyId() : familyId;
            SessionData touched = new SessionData(session.sid(), effectiveFamily,
                    session.userAgent(), session.ipAddress(), session.country(), session.city(),
                    session.startedAt(), Instant.now());
            redis.execute(TOUCH_SESSION,
                    List.of(sessionKey(userId, sid), legacySessionKey(userId), sessionIndexKey(userId)),
                    write(touched), String.valueOf(ttl.toMillis()),
                    String.valueOf(expiresAt(ttl)), sid);
        });
    }

    /** {@inheritDoc} */
    @Override
    public Optional<SessionData> findSession(UUID userId, String sid) {
        if (sid == null || sid.isBlank()) {
            return Optional.empty();
        }
        String current = redis.opsForValue().get(sessionKey(userId, sid));
        if (current != null) {
            return Optional.of(readSession(current));
        }
        String legacy = redis.opsForValue().get(legacySessionKey(userId));
        return sid != null && sid.equals(legacy)
                ? Optional.of(legacySession(sid))
                : Optional.empty();
    }

    /** {@inheritDoc} */
    @Override
    public List<SessionData> findSessions(UUID userId) {
        String index = sessionIndexKey(userId);
        redis.opsForZSet().removeRangeByScore(index, 0, Instant.now().toEpochMilli());
        var ids = redis.opsForZSet().range(index, 0, -1);
        List<SessionData> sessions = new ArrayList<>();
        if (ids != null && !ids.isEmpty()) {
            List<String> sessionIds = new ArrayList<>(ids);
            List<String> keys = sessionIds.stream().map(sid -> sessionKey(userId, sid)).toList();
            List<String> values = redis.opsForValue().multiGet(keys);
            if (values != null) {
                for (int i = 0; i < values.size(); i++) {
                    String value = values.get(i);
                    if (value == null) {
                        redis.opsForZSet().remove(index, sessionIds.get(i));
                    } else {
                        sessions.add(readSession(value));
                    }
                }
            }
        }
        String legacySid = redis.opsForValue().get(legacySessionKey(userId));
        if (legacySid != null && sessions.stream().noneMatch(s -> s.sid().equals(legacySid))) {
            sessions.add(legacySession(legacySid));
        }
        return sessions.stream()
                .sorted(Comparator.comparing(SessionData::lastUsedAt,
                        Comparator.nullsFirst(Comparator.<Instant>naturalOrder())).reversed())
                .toList();
    }

    /**
     * Retrieves the most recently active session id for a user, if present.
     * Subclasses may override this method to customize session lookup.
     *
     * @param userId user identifier
     * @return optional containing the active session id, or empty
     */
    @Override
    public Optional<String> findSessionId(UUID userId) {
        return findSessions(userId).stream().findFirst().map(SessionData::sid);
    }

    /** {@inheritDoc} */
    @Override
    public void deleteSession(UUID userId, String sid) {
        if (sid == null || sid.isBlank()) {
            return;
        }
        redis.execute(DELETE_SESSION,
                List.of(sessionKey(userId, sid), legacySessionKey(userId), sessionIndexKey(userId)),
                sid);
    }

    /**
     * Deletes all indexed sessions for the user; unindexed keys expire naturally.
     * Subclasses may override this method to customize session removal.
     *
     * @param userId user identifier
     */
    @Override
    public void deleteSession(UUID userId) {
        Set<String> keys = new LinkedHashSet<>();
        Set<String> indexed = redis.opsForZSet().range(sessionIndexKey(userId), 0, -1);
        if (indexed != null) {
            indexed.forEach(sid -> keys.add(sessionKey(userId, sid)));
        }
        keys.add(sessionIndexKey(userId));
        keys.add(legacySessionKey(userId));
        redis.delete(keys);
        // DEC-56: the one chokepoint of password change/reset, deactivate, changeRole and
        // revokeTerms. Whatever ends every session also ends every trusted device.
        trustedDevices.revokeAll(userId);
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

    /** {@inheritDoc} */
    @Override
    public Optional<Duration> checkRateLimit(String bucket, String key, Duration window, int max,
                                             boolean resetOnLock) {
        Long lockMs = redis.execute(
                CHECK_RATE_LIMIT,
                List.of(lockKey(bucket, key), counterKey(bucket, key), strikesKey(bucket, key)),
                String.valueOf(window.toSeconds()),
                String.valueOf(max),
                String.valueOf(lockout.base().toMillis()),
                String.valueOf(lockout.max().toMillis()),
                String.valueOf(lockout.strikeTtl().toSeconds()),
                resetOnLock ? "1" : "0");
        if (lockMs == null || lockMs <= 0) {
            return Optional.empty();
        }
        return Optional.of(ceilToSeconds(lockMs));
    }

    /**
     * Clears the counter, strikes and lock of a bucket for a key.
     * Subclasses may override this method to customize rate-limit clearing.
     *
     * @param bucket namespace of the limit
     * @param key the value being cleared
     */
    @Override
    public void clearRateLimit(String bucket, String key) {
        redis.delete(List.of(lockKey(bucket, key), counterKey(bucket, key), strikesKey(bucket, key)));
    }

    private String lockKey(String bucket, String key) {
        return LOCK_PREFIX + bucket + ":" + key;
    }

    private String counterKey(String bucket, String key) {
        return RATE_LIMIT_PREFIX + bucket + ":" + key;
    }

    private String strikesKey(String bucket, String key) {
        return STRIKES_PREFIX + bucket + ":" + key;
    }

    private String sessionKey(UUID userId, String sid) {
        return SESSION_PREFIX + userId + ":" + sid;
    }

    private String legacySessionKey(UUID userId) {
        return SESSION_PREFIX + userId;
    }

    private String sessionIndexKey(UUID userId) {
        return SESSION_INDEX_PREFIX + userId;
    }

    private double expiresAt(Duration ttl) {
        return Instant.now().plus(ttl).toEpochMilli();
    }

    private SessionData legacySession(String sid) {
        // A session created before the per-session layout carries no metadata: its
        // timestamps are unknown, and null says so (the UI shows "no data").
        return new SessionData(sid, null, null, null, null, null, null, null);
    }

    /**
     * The real remaining lock time, rounded up so a caller never tells a
     * client to retry a millisecond too early.
     *
     * @param millis milliseconds remaining on the lock
     * @return the same duration, ceiled to whole seconds, at least one
     */
    private static Duration ceilToSeconds(long millis) {
        long seconds = (millis + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND;
        return Duration.ofSeconds(Math.max(seconds, 1));
    }

    private String write(Object data) {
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

    private SessionData readSession(String json) {
        try {
            return mapper.readValue(json, SessionData.class);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
