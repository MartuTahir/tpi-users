package ar.edu.utn.frc.tup.p4.usersservice.auth.store.impl;

import org.springframework.data.redis.core.script.DefaultRedisScript;

/**
 * DEC-56: the Lua scripts of the trusted-device store. Each one is a single atomic step, in
 * the model of the refresh-token scripts of {@link RedisTokenStore}.
 *
 * <p>The device and token keys are built inside the scripts from the prefixes passed as
 * arguments, because the key to read depends on the value of another one (the token index
 * names its device). That is fine on the single Redis node this service runs against; it
 * would need hash tags on a cluster.
 */
@SuppressWarnings("PMD.CommentSize")
final class TrustedDeviceScripts {

    /** Key prefix of one device: {@code trusted_device:{userId}:{deviceId}}. */
    static final String DEVICE_PREFIX = "trusted_device:";

    /** Key prefix of a user's ranking: {@code trusted_devices:{userId}}. */
    static final String INDEX_PREFIX = "trusted_devices:";

    /** Key prefix of the token index: {@code trusted_device_token:{tokenHash}}. */
    static final String TOKEN_PREFIX = "trusted_device_token:";

    /** Key prefix of the rotated-token marker. Outside the {@code refresh:} namespace on purpose. */
    static final String ROTATED_PREFIX = "rotado:trusted_device:";

    /** Key prefix of the last mass revocation of a user. */
    static final String REVOKED_AT_PREFIX = "trusted_devices_revoked_at:";

    /** Reply prefix: the token was rotated. */
    static final char ROTATED = 'R';
    /** Reply prefix: the token had been rotated before, outside the grace window. */
    static final char REUSED = 'T';
    /** Reply prefix: the token had been rotated a moment ago. */
    static final char GRACE = 'G';
    /** Reply prefix: the device was discarded because it fell out of the ranking. */
    static final char DROPPED = 'D';

    /** Removes one device and its token index; answers whether the device existed. */
    private static final String REMOVE = """
            local function remove(uid, did, zkey, dprefix, tprefix)
              local dkey = dprefix .. uid .. ':' .. did
              local raw = redis.call('GET', dkey)
              local existed = false
              if raw then
                existed = true
                local ok, d = pcall(cjson.decode, raw)
                if ok and d['tokenHash'] then
                  redis.call('DEL', tprefix .. d['tokenHash'])
                end
                redis.call('DEL', dkey)
              end
              redis.call('ZREM', zkey, did)
              return existed
            end
            local function evict(uid, zkey, keep, dprefix, tprefix)
              local out = {}
              local n = redis.call('ZCARD', zkey)
              while n > keep do
                local did = redis.call('ZRANGE', zkey, 0, 0)[1]
                if remove(uid, did, zkey, dprefix, tprefix) then
                  out[#out + 1] = did
                end
                n = n - 1
              end
              return out
            end
            """;

    /**
     * Discards the least recently used devices beyond the limit.
     * KEYS: 1=ranking. ARGV: 1=userId 2=keep 3=device prefix 4=token prefix.
     * Replies with the discarded ids, comma separated.
     */
    static final DefaultRedisScript<String> TRIM = new DefaultRedisScript<>(REMOVE + """
            return table.concat(evict(ARGV[1], KEYS[1], tonumber(ARGV[2]), ARGV[3], ARGV[4]), ',')
            """, String.class);

    /**
     * Stores a device after making room for it.
     * KEYS: 1=ranking 2=device 3=token index. ARGV: 1=userId 2=keep 3=device prefix
     * 4=token prefix 5=json 6=ttl(ms) 7=now(ms) 8=deviceId.
     * Replies with the discarded ids, comma separated.
     */
    static final DefaultRedisScript<String> REGISTER = new DefaultRedisScript<>(REMOVE + """
            local evicted = evict(ARGV[1], KEYS[1], tonumber(ARGV[2]), ARGV[3], ARGV[4])
            redis.call('SET', KEYS[2], ARGV[5], 'PX', tonumber(ARGV[6]))
            redis.call('SET', KEYS[3], ARGV[1] .. ':' .. ARGV[8], 'PX', tonumber(ARGV[6]))
            redis.call('ZADD', KEYS[1], tonumber(ARGV[7]), ARGV[8])
            redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[6]))
            return table.concat(evicted, ',')
            """, String.class);

    /**
     * Presents a token. A device issued before the last mass revocation is discarded; one issued in
     * the very same millisecond survives, because the revocation removes every device that existed
     * and so a survivor with that stamp was registered after it.
     * KEYS: 1=token index 2=rotated marker 3=ranking 4=revoked-at.
     * ARGV: 1=userId 2=new hash 3=now(ms) 4=ttl(ms) 5=marker ttl(ms) 6=grace(ms) 7=limit
     * 8=operating system 9=device prefix 10=token prefix.
     * Replies "R"+previous json, "T" (reuse), "G" (grace replay), "D"+id (dropped) or "U".
     */
    static final DefaultRedisScript<String> ROTATE = new DefaultRedisScript<>(REMOVE + """
            local ref = redis.call('GET', KEYS[1])
            if not ref then
              local m = redis.call('GET', KEYS[2])
              if not m then
                return 'U'
              end
              local uid, did, at = string.match(m, '^([^:]+):([^:]+):(%d+)$')
              if uid ~= ARGV[1] then
                return 'U'
              end
              if tonumber(ARGV[3]) - tonumber(at) <= tonumber(ARGV[6]) then
                return 'G'
              end
              return 'T' .. did
            end
            local uid, did = string.match(ref, '^([^:]+):(.+)$')
            if uid ~= ARGV[1] then
              return 'U'
            end
            local dkey = ARGV[9] .. uid .. ':' .. did
            local raw = redis.call('GET', dkey)
            if not raw then
              redis.call('DEL', KEYS[1])
              return 'U'
            end
            local d = cjson.decode(raw)
            local revokedAt = redis.call('GET', KEYS[4])
            if revokedAt and tonumber(d['tokenIssuedAt']) < tonumber(revokedAt) then
              remove(uid, did, KEYS[3], ARGV[9], ARGV[10])
              return 'U'
            end
            local rank = redis.call('ZREVRANK', KEYS[3], did)
            if tonumber(ARGV[7]) <= 0 or not rank then
              remove(uid, did, KEYS[3], ARGV[9], ARGV[10])
              return 'D' .. did
            end
            if d['osFamily'] ~= ARGV[8] then
              return 'U'
            end
            d['tokenHash'] = ARGV[2]
            d['tokenIssuedAt'] = tonumber(ARGV[3])
            d['lastUsedAt'] = tonumber(ARGV[3])
            redis.call('DEL', KEYS[1])
            redis.call('SET', KEYS[2], uid .. ':' .. did .. ':' .. ARGV[3], 'PX', tonumber(ARGV[5]))
            redis.call('SET', ARGV[10] .. ARGV[2], uid .. ':' .. did, 'PX', tonumber(ARGV[4]))
            redis.call('SET', dkey, cjson.encode(d), 'PX', tonumber(ARGV[4]))
            redis.call('ZADD', KEYS[3], tonumber(ARGV[3]), did)
            redis.call('PEXPIRE', KEYS[3], tonumber(ARGV[4]))
            return 'R' .. raw
            """, String.class);

    /**
     * Puts a rotated device back as it was. Does nothing when the device is gone or already
     * holds another token (a revocation or a newer rotation won).
     * KEYS: 1=ranking 2=device 3=new token index 4=rotated marker 5=old token index.
     * ARGV: 1=previous json 2=ttl(ms) 3=previous last use(ms) 4=deviceId 5=userId:deviceId
     * 6=new hash.
     */
    static final DefaultRedisScript<Long> UNDO_ROTATE = new DefaultRedisScript<>("""
            local raw = redis.call('GET', KEYS[2])
            if not raw then
              return 0
            end
            if cjson.decode(raw)['tokenHash'] ~= ARGV[6] then
              return 0
            end
            redis.call('DEL', KEYS[3])
            redis.call('DEL', KEYS[4])
            redis.call('SET', KEYS[5], ARGV[5], 'PX', tonumber(ARGV[2]))
            redis.call('SET', KEYS[2], ARGV[1], 'PX', tonumber(ARGV[2]))
            redis.call('ZADD', KEYS[1], tonumber(ARGV[3]), ARGV[4])
            return 1
            """, Long.class);

    /**
     * Changes the label of a device without touching its lifetime, its score or its token, and
     * replies with the device as stored, so the caller needs no second read.
     * KEYS: 1=device. ARGV: 1=name (empty clears it). Replies the device json, or an empty string
     * when the device does not exist.
     */
    static final DefaultRedisScript<String> RENAME = new DefaultRedisScript<>("""
            local raw = redis.call('GET', KEYS[1])
            if not raw then
              return ''
            end
            local d = cjson.decode(raw)
            if ARGV[1] == '' then
              d['name'] = cjson.null
            else
              d['name'] = ARGV[1]
            end
            local encoded = cjson.encode(d)
            redis.call('SET', KEYS[1], encoded, 'KEEPTTL')
            return encoded
            """, String.class);

    /**
     * Removes one device. KEYS: 1=ranking. ARGV: 1=userId 2=deviceId 3=device prefix 4=token prefix.
     */
    static final DefaultRedisScript<Long> DELETE = new DefaultRedisScript<>(REMOVE + """
            if remove(ARGV[1], ARGV[2], KEYS[1], ARGV[3], ARGV[4]) then
              return 1
            end
            return 0
            """, Long.class);

    /**
     * Removes every device of a user and stamps the moment.
     * KEYS: 1=ranking 2=revoked-at. ARGV: 1=userId 2=device prefix 3=token prefix 4=now(ms) 5=ttl(ms).
     * Replies with the removed ids, comma separated.
     */
    static final DefaultRedisScript<String> REVOKE_ALL = new DefaultRedisScript<>(REMOVE + """
            local out = {}
            for _, did in ipairs(redis.call('ZRANGE', KEYS[1], 0, -1)) do
              if remove(ARGV[1], did, KEYS[1], ARGV[2], ARGV[3]) then
                out[#out + 1] = did
              end
            end
            redis.call('DEL', KEYS[1])
            redis.call('SET', KEYS[2], ARGV[4], 'PX', tonumber(ARGV[5]))
            return table.concat(out, ',')
            """, String.class);

    private TrustedDeviceScripts() { }
}
