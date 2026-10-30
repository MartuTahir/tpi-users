package ar.edu.utn.frc.tup.p4.usersservice.auth.store.impl;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TrustedDeviceData;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TrustedDeviceStore;
import ar.edu.utn.frc.tup.p4.usersservice.config.TrustedDeviceProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Redis implementation of {@link TrustedDeviceStore}. The layout and the scripts are
 * described in {@code docs/SPEC-trusted-devices.md}.
 */
@SuppressWarnings("PMD.CommentSize")
@Component
public class RedisTrustedDeviceStore implements TrustedDeviceStore {

    /** Redis access. */
    private final StringRedisTemplate redis;

    /** Serialises the device record. */
    private final ObjectMapper mapper;

    /** Lifetimes and the hard ceiling. */
    private final TrustedDeviceProperties props;

    /** Source of "now"; tests move it. */
    private final Clock clock;

    /**
     * @param redisTemplate string access to Redis
     * @param objectMapper serialises the device record
     * @param properties lifetimes and the hard ceiling
     * @param timeSource source of "now"
     */
    public RedisTrustedDeviceStore(StringRedisTemplate redisTemplate, ObjectMapper objectMapper,
                                   TrustedDeviceProperties properties, Clock timeSource) {
        this.redis = redisTemplate;
        this.mapper = objectMapper;
        this.props = properties;
        this.clock = timeSource;
    }

    /** {@inheritDoc} */
    @Override
    public Rotation rotate(UUID userId, String tokenHash, String newTokenHash, String osFamily, int maxDevices) {
        long now = clock.millis();
        String reply = redis.execute(TrustedDeviceScripts.ROTATE,
                List.of(TrustedDeviceScripts.TOKEN_PREFIX + tokenHash,
                        TrustedDeviceScripts.ROTATED_PREFIX + tokenHash,
                        indexKey(userId), TrustedDeviceScripts.REVOKED_AT_PREFIX + userId),
                userId.toString(), newTokenHash, String.valueOf(now),
                String.valueOf(props.ttl().toMillis()), String.valueOf(props.reuseMarkerTtl().toMillis()),
                String.valueOf(props.reuseGrace().toMillis()), String.valueOf(effective(maxDevices)),
                osFamily == null ? "" : osFamily,
                TrustedDeviceScripts.DEVICE_PREFIX, TrustedDeviceScripts.TOKEN_PREFIX);
        if (reply == null || reply.isEmpty()) {
            return new Rotation.Unknown();
        }
        String rest = reply.substring(1);
        return switch (reply.charAt(0)) {
            case TrustedDeviceScripts.ROTATED -> {
                TrustedDeviceData previous = read(rest);
                yield new Rotation.Rotated(previous, new TrustedDeviceData(previous.id(), newTokenHash, now,
                        previous.device(), previous.browser(), previous.osFamily(), previous.ipAddress(),
                        previous.country(), previous.city(), previous.createdAt(), now, previous.name(), previous.epoch()));
            }
            case TrustedDeviceScripts.REUSED -> new Rotation.Reused(rest);
            case TrustedDeviceScripts.GRACE -> new Rotation.GraceReplay();
            case TrustedDeviceScripts.DROPPED -> new Rotation.Dropped(rest);
            default -> new Rotation.Unknown();
        };
    }

    /** {@inheritDoc} */
    @Override
    public void undoRotate(UUID userId, Rotation.Rotated rotated) {
        TrustedDeviceData previous = rotated.previous();
        redis.execute(TrustedDeviceScripts.UNDO_ROTATE,
                List.of(indexKey(userId), deviceKey(userId, previous.id()),
                        TrustedDeviceScripts.TOKEN_PREFIX + rotated.current().tokenHash(),
                        TrustedDeviceScripts.ROTATED_PREFIX + previous.tokenHash(),
                        TrustedDeviceScripts.TOKEN_PREFIX + previous.tokenHash()),
                write(previous), String.valueOf(props.ttl().toMillis()),
                String.valueOf(previous.lastUsedAt()), previous.id(), userId + ":" + previous.id(),
                rotated.current().tokenHash());
    }

    /** {@inheritDoc} */
    @Override
    public List<String> register(UUID userId, TrustedDeviceData device, int maxDevices) {
        int keep = Math.max(0, effective(maxDevices) - 1);
        String reply = redis.execute(TrustedDeviceScripts.REGISTER,
                List.of(indexKey(userId), deviceKey(userId, device.id()),
                        TrustedDeviceScripts.TOKEN_PREFIX + device.tokenHash()),
                userId.toString(), String.valueOf(keep), TrustedDeviceScripts.DEVICE_PREFIX,
                TrustedDeviceScripts.TOKEN_PREFIX, write(device), String.valueOf(props.ttl().toMillis()),
                String.valueOf(device.lastUsedAt()), device.id());
        return ids(reply);
    }

    /** {@inheritDoc} */
    @Override
    public List<String> trim(UUID userId, int maxDevices) {
        String reply = redis.execute(TrustedDeviceScripts.TRIM, List.of(indexKey(userId)),
                userId.toString(), String.valueOf(effective(maxDevices)),
                TrustedDeviceScripts.DEVICE_PREFIX, TrustedDeviceScripts.TOKEN_PREFIX);
        return ids(reply);
    }

    /** {@inheritDoc} */
    @Override
    public List<TrustedDeviceData> list(UUID userId) {
        var members = redis.opsForZSet().reverseRange(indexKey(userId), 0, -1);
        List<TrustedDeviceData> devices = new ArrayList<>();
        if (members == null) {
            return devices;
        }
        for (String id : members) {
            String raw = redis.opsForValue().get(deviceKey(userId, id));
            if (raw == null) {
                redis.opsForZSet().remove(indexKey(userId), id);
            } else {
                devices.add(read(raw));
            }
        }
        return devices;
    }

    /** {@inheritDoc} */
    @Override
    public Optional<TrustedDeviceData> find(UUID userId, String deviceId) {
        return Optional.ofNullable(redis.opsForValue().get(deviceKey(userId, deviceId))).map(this::read);
    }

    /** {@inheritDoc} */
    @Override
    public Optional<TrustedDeviceData> rename(UUID userId, String deviceId, String name) {
        String reply = redis.execute(TrustedDeviceScripts.RENAME, List.of(deviceKey(userId, deviceId)),
                name == null ? "" : name);
        return reply == null || reply.isEmpty() ? Optional.empty() : Optional.of(read(reply));
    }

    /** {@inheritDoc} */
    @Override
    public boolean delete(UUID userId, String deviceId) {
        Long removed = redis.execute(TrustedDeviceScripts.DELETE, List.of(indexKey(userId)),
                userId.toString(), deviceId, TrustedDeviceScripts.DEVICE_PREFIX, TrustedDeviceScripts.TOKEN_PREFIX);
        return removed != null && removed > 0;
    }

    /** {@inheritDoc} */
    @Override
    public List<String> revokeAll(UUID userId) {
        String reply = redis.execute(TrustedDeviceScripts.REVOKE_ALL,
                List.of(indexKey(userId), TrustedDeviceScripts.REVOKED_AT_PREFIX + userId),
                userId.toString(), TrustedDeviceScripts.DEVICE_PREFIX, TrustedDeviceScripts.TOKEN_PREFIX,
                String.valueOf(clock.millis()), String.valueOf(props.ttl().toMillis()));
        return ids(reply);
    }

    /**
     * The limit actually applied: never above the hard ceiling, never negative.
     *
     * @param maxDevices the limit asked for
     * @return the limit to enforce
     */
    private int effective(int maxDevices) {
        return Math.max(0, Math.min(maxDevices, props.hardMaxDevices()));
    }

    private static String indexKey(UUID userId) {
        return TrustedDeviceScripts.INDEX_PREFIX + userId;
    }

    private static String deviceKey(UUID userId, String deviceId) {
        return TrustedDeviceScripts.DEVICE_PREFIX + userId + ":" + deviceId;
    }

    private static List<String> ids(String reply) {
        if (reply == null || reply.isBlank()) {
            return List.of();
        }
        return Arrays.asList(reply.split(","));
    }

    private String write(TrustedDeviceData device) {
        try {
            return mapper.writeValueAsString(device);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot serialise a trusted device", exception);
        }
    }

    private TrustedDeviceData read(String json) {
        try {
            return mapper.readValue(json, TrustedDeviceData.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot read a trusted device", exception);
        }
    }
}
