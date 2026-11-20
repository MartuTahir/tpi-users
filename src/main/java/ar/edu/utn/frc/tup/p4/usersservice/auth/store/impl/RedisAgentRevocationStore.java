package ar.edu.utn.frc.tup.p4.usersservice.auth.store.impl;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.AgentRevocationStore;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/** Redis adapter for agent token liveness markers. */
@Component
public class RedisAgentRevocationStore implements AgentRevocationStore {

    /** Compares and extends a marker in one Redis operation. */
    private static final DefaultRedisScript<Long> AUTHORIZE_SCRIPT = new DefaultRedisScript<>("""
            local current = redis.call('GET', KEYS[1])
            local expiry = tonumber(ARGV[1])
            if not current or expiry > tonumber(current) then
                redis.call('SET', KEYS[1], ARGV[1], 'EX', ARGV[2])
                return 1
            end
            return 0
            """, Long.class);

    /** Redis client shared by the authentication stores. */
    private final StringRedisTemplate redis;

    /**
     * Creates the adapter over Redis.
     *
     * @param redisTemplate shared Redis client
     */
    public RedisAgentRevocationStore(StringRedisTemplate redisTemplate) {
        this.redis = redisTemplate;
    }

    /** {@inheritDoc} */
    @Override
    public void authorize(UUID patId, long expiryEpochSeconds, long ttlSeconds) {
        redis.execute(AUTHORIZE_SCRIPT, List.of(AgentRevocationStore.key(patId)),
                Long.toString(expiryEpochSeconds), Long.toString(ttlSeconds));
    }

    /** {@inheritDoc} */
    @Override
    public void revoke(UUID patId) {
        redis.delete(AgentRevocationStore.key(patId));
    }
}
