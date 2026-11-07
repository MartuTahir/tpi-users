package ar.edu.utn.frc.tup.p4.usersservice.shared.locks;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Duration;
import java.util.List;

/**
 * Generic Redis lease that keeps a scheduled job on one instance at a time.
 *
 * <p>Same semantics as the dedicated lock beans (SET NX PX, owner-checked
 * renew and release), parameterised by key and TTL so each new job does not
 * need its own copy of the Lua scripts. Tokens are never logged.</p>
 */
public final class JobLease {

    /** Delete only the lease still owned by this acquisition. */
    private static final DefaultRedisScript<Long> RELEASE_SCRIPT =
            new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
              return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    /** Extend only a lease that is still owned by this acquisition. */
    private static final DefaultRedisScript<Long> RENEW_SCRIPT =
            new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
              return redis.call('PEXPIRE', KEYS[1], ARGV[2])
            end
            return 0
            """, Long.class);

    /** Existing Redis client. */
    private final StringRedisTemplate redis;

    /** Lease key. */
    private final String key;

    /** Crash-recovery lease duration. */
    private final Duration ttl;

    /**
     * @param redisTemplate existing Redis client
     * @param leaseKey      lease key, e.g. users:privacy:deadline-scan:lock
     * @param leaseTtl      crash-recovery lease duration
     */
    public JobLease(StringRedisTemplate redisTemplate, String leaseKey,
                    Duration leaseTtl) {
        this.redis = redisTemplate;
        this.key = leaseKey;
        this.ttl = leaseTtl;
    }

    /**
     * Atomically acquires an expiring lease using SET NX.
     * @param owner unique token for this acquisition
     * @return whether this acquisition owns the lease
     */
    public boolean acquire(String owner) {
        return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, owner, ttl));
    }

    /**
     * Revalidates ownership and renews the lease.
     * @param owner token returned by the caller's own acquisition
     * @return false if the lease was lost
     */
    public boolean renew(String owner) {
        return Long.valueOf(1).equals(redis.execute(
                RENEW_SCRIPT, List.of(key), owner, String.valueOf(ttl.toMillis())));
    }

    /**
     * Releases only the caller's lease, including after TTL rollover.
     * @param owner token of the acquisition being released
     */
    public void release(String owner) {
        redis.execute(RELEASE_SCRIPT, List.of(key), owner);
    }
}
