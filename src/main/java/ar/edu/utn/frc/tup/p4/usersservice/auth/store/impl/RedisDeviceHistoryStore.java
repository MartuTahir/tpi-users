package ar.edu.utn.frc.tup.p4.usersservice.auth.store.impl;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.DeviceHistoryStore;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Redis implementation of {@link DeviceHistoryStore}. Two hashes mirror each other:
 * {@code device-users:{deviceId}} (user id to value) and {@code user-devices:{userId}}
 * (device id to value). A value is {@code firstSeenMs:expiresAtMs}. The key expires with the
 * latest pair written to it; a pair that expired earlier is ignored on read.
 */
@SuppressWarnings("PMD.CommentSize")
@Component
public final class RedisDeviceHistoryStore implements DeviceHistoryStore {

    /** Redis key prefix of the users of a device. */
    private static final String DEVICE_USERS_PREFIX = "device-users:";

    /** Redis key prefix of the devices of a user. */
    private static final String USER_DEVICES_PREFIX = "user-devices:";

    /** Separates the two numbers of a stored value. */
    private static final char SEPARATOR = ':';

    /**
     * Writes both sides of a pair, keeping the first time it was seen unless it already
     * expired. KEYS: 1=device-users 2=user-devices. ARGV: 1=user id 2=device id 3=now ms
     * 4=retention ms.
     */
    private static final DefaultRedisScript<Long> RECORD_SCRIPT = new DefaultRedisScript<>(
            """
            local now = tonumber(ARGV[3])
            local ttl = tonumber(ARGV[4])
            local function purge(key)
              local all = redis.call('HGETALL', key)
              for i = 1, #all, 2 do
                local sep = string.find(all[i + 1], ':', 1, true)
                if tonumber(string.sub(all[i + 1], sep + 1)) <= now then
                  redis.call('HDEL', key, all[i])
                end
              end
            end
            purge(KEYS[1])
            purge(KEYS[2])
            local first = now
            local current = redis.call('HGET', KEYS[1], ARGV[1])
            if current then
              local sep = string.find(current, ':', 1, true)
              local seen = tonumber(string.sub(current, 1, sep - 1))
              local expires = tonumber(string.sub(current, sep + 1))
              if expires > now then
                first = seen
              end
            end
            local value = first .. ':' .. (now + ttl)
            redis.call('HSET', KEYS[1], ARGV[1], value)
            redis.call('HSET', KEYS[2], ARGV[2], value)
            redis.call('PEXPIRE', KEYS[1], ttl)
            redis.call('PEXPIRE', KEYS[2], ttl)
            return 1
            """,
            Long.class);

    /** Redis client. */
    private final StringRedisTemplate redis;

    /**
     * @param redisTemplate Redis client
     */
    public RedisDeviceHistoryStore(StringRedisTemplate redisTemplate) {
        this.redis = redisTemplate;
    }

    @Override
    public void record(UUID userId, String deviceId, Instant now, Duration retention) {
        redis.execute(RECORD_SCRIPT,
                List.of(DEVICE_USERS_PREFIX + deviceId, USER_DEVICES_PREFIX + userId),
                userId.toString(), deviceId, Long.toString(now.toEpochMilli()),
                Long.toString(retention.toMillis()));
    }

    @Override
    public Map<String, Instant> devicesOf(UUID userId, Instant now) {
        return live(USER_DEVICES_PREFIX + userId, now);
    }

    @Override
    public Map<UUID, Instant> usersOf(String deviceId, Instant now) {
        Map<UUID, Instant> users = new HashMap<>();
        live(DEVICE_USERS_PREFIX + deviceId, now).forEach((id, seen) -> users.put(UUID.fromString(id), seen));
        return users;
    }

    private Map<String, Instant> live(String key, Instant now) {
        Map<String, Instant> live = new HashMap<>();
        for (Map.Entry<Object, Object> entry : redis.opsForHash().entries(key).entrySet()) {
            String value = String.valueOf(entry.getValue());
            int separator = value.indexOf(SEPARATOR);
            long seen = Long.parseLong(value.substring(0, separator));
            long expires = Long.parseLong(value.substring(separator + 1));
            if (expires > now.toEpochMilli()) {
                live.put(String.valueOf(entry.getKey()), Instant.ofEpochMilli(seen));
            }
        }
        return live;
    }
}
