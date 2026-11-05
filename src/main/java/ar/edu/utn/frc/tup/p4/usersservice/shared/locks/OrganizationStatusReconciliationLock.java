package ar.edu.utn.frc.tup.p4.usersservice.shared.locks;

import ar.edu.utn.frc.tup.p4.usersservice.config.OrganizationStatusReconciliationProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/** Redis lease that keeps the status sweep on one instance at a time. */
@Component
public class OrganizationStatusReconciliationLock {

    /** Shared lease key; ownership tokens are never logged. */
    static final String KEY = "users:organizations:status-reconciliation:lock";

    /** Delete only the lease still owned by this acquisition. */
    private static final DefaultRedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
              return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    /** Existing Redis client. */
    private final StringRedisTemplate redis;

    /** Crash-recovery lease duration. */
    private final Duration ttl;

    /**
     * @param redisTemplate existing Redis client
     * @param properties configured lease duration
     */
    public OrganizationStatusReconciliationLock(StringRedisTemplate redisTemplate,
                                                OrganizationStatusReconciliationProperties properties) {
        this.redis = redisTemplate;
        this.ttl = properties.lockTtl();
    }

    /**
     * Atomically acquires an expiring lease using SET NX.
     * @param owner unique token for this acquisition
     * @return whether this acquisition owns the lease
     */
    public boolean acquire(String owner) {
        return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(KEY, owner, ttl));
    }

    /**
     * Releases only the caller's lease, including after TTL rollover.
     * @param owner token of the acquisition being released
     */
    public void release(String owner) {
        redis.execute(RELEASE_SCRIPT, List.of(KEY), owner);
    }
}
