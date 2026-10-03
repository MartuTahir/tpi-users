package ar.edu.utn.frc.tup.p4.usersservice.shared.locks;

import ar.edu.utn.frc.tup.p4.usersservice.config.WhitelistRequestProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/** Redis lease adapter kept outside users/, which cannot depend on Redis directly. */
@Component
public class WhitelistRequestExpirationLock {

    /** Shared lease key; ownership tokens are never logged. */
    static final String KEY = "users:whitelist:requests:expiration:lock";

    /** Delete only the lease still owned by this acquisition. */
    private static final DefaultRedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
              return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    /** Extend only a lease that has not expired or been acquired by another instance. */
    private static final DefaultRedisScript<Long> RENEW_SCRIPT = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
              return redis.call('PEXPIRE', KEYS[1], ARGV[2])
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
    public WhitelistRequestExpirationLock(StringRedisTemplate redisTemplate, WhitelistRequestProperties properties) {
        this.redis = redisTemplate;
        this.ttl = properties.expirationLockTtl();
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
     * Revalidates ownership before another row is processed and renews the lease.
     * @param owner token returned to the job by its own acquisition
     * @return false if the lease was lost
     */
    public boolean renew(String owner) {
        return Long.valueOf(1).equals(redis.execute(RENEW_SCRIPT, List.of(KEY), owner, String.valueOf(ttl.toMillis())));
    }

    /**
     * Releases only the caller's lease, including after TTL rollover.
     * @param owner token of the acquisition being released
     */
    public void release(String owner) {
        redis.execute(RELEASE_SCRIPT, List.of(KEY), owner);
    }
}
