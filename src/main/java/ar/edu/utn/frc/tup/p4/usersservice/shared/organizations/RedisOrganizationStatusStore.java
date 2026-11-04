package ar.edu.utn.frc.tup.p4.usersservice.shared.organizations;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Redis representation of organization state consumed by the gateway. */
@Component
public final class RedisOrganizationStatusStore implements OrganizationStatusStore {

    /** Allowed persisted status values. */
    private static final Set<String> STATUSES = Set.of("ACTIVE", "SUSPENDED");

    /**
     * Compare-and-set on the revision. A missing revision accepts any write, so a
     * flushed Redis is repopulated from the database; an equal revision is accepted
     * so a write by a binary that does not track revisions is corrected.
     * Returns 0 for stale, 1 for unchanged and 2 for written.
     */
    private static final DefaultRedisScript<Long> WRITE_SCRIPT = new DefaultRedisScript<>("""
            local revision = redis.call('GET', KEYS[2])
            if revision and tonumber(revision) > tonumber(ARGV[2]) then
              return 0
            end
            if revision ~= ARGV[2] then
              redis.call('SET', KEYS[2], ARGV[2])
            end
            if redis.call('GET', KEYS[1]) == ARGV[1] then
              return 1
            end
            redis.call('SET', KEYS[1], ARGV[1])
            return 2
            """, Long.class);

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

    /** Returns the revision key beside the status key; the gateway ignores it.
     *
     * @param organizationId organization identifier
     * @return Redis key for the revision of the live organization status
     */
    public static String revisionKey(UUID organizationId) {
        return "organization:" + organizationId + ":status-revision";
    }

    @Override
    public WriteResult write(UUID organizationId, String status, long revision) {
        if (!STATUSES.contains(status)) {
            throw new IllegalArgumentException("Organization status must be ACTIVE or SUSPENDED.");
        }
        Long outcome = redis.execute(WRITE_SCRIPT,
                List.of(key(organizationId), revisionKey(organizationId)), status, String.valueOf(revision));
        if (outcome == null) {
            throw new IllegalStateException("Redis returned no result for the organization status write.");
        }
        return switch (outcome.intValue()) {
            case 0 -> WriteResult.STALE;
            case 1 -> WriteResult.UNCHANGED;
            default -> WriteResult.WRITTEN;
        };
    }
}
