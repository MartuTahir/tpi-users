package ar.edu.utn.frc.tup.p4.usersservice.shared.organizations;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.UUID;

/** Redis representation of organization state consumed by the gateway. */
@Component
public final class RedisOrganizationStatusStore implements OrganizationStatusStore {

    /** Allowed persisted status values. */
    private static final Set<String> STATUSES = Set.of("ACTIVE", "SUSPENDED");

    /** Redis client. */
    private final StringRedisTemplate redis;

    /**
     * Creates the Redis store.
     *
     * @param redisTemplate Redis client
     */
    public RedisOrganizationStatusStore(StringRedisTemplate redisTemplate) {
        this.redis = redisTemplate;
    }

    /** Returns the key shared with the API gateway.
     *
     * @param organizationId organization identifier
     * @return Redis key for the live organization status
     */
    public static String key(UUID organizationId) {
        return "organization:" + organizationId + ":status";
    }

    @Override
    public void write(UUID organizationId, String status) {
        if (!STATUSES.contains(status)) {
            throw new IllegalArgumentException("Organization status must be ACTIVE or SUSPENDED.");
        }
        redis.opsForValue().set(key(organizationId), status);
    }
}
