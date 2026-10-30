package ar.edu.utn.frc.tup.p4.usersservice.auth.store.impl;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore.RefreshData;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Duration;
import java.util.List;

/** Atomic family ownership, expiry and SID closure on standalone Redis. */
final class RefreshFamilyRegistry {
    /** Maximum lifetime accepted by the parameter catalogue, also covering legacy data. */
    private static final Duration LEGACY_HORIZON = Duration.ofDays(30);
    /** Metadata is outside the opaque refresh-token namespace. */
    static final String PREFIX = "refresh-family:v1:";
    /** Atomic issuance with a monotonic absolute family horizon. */
    private static final DefaultRedisScript<Long> SAVE_SCRIPT = script("save-refresh-family.lua");
    /** Atomic tombstone retention and associated SID closure. */
    private static final DefaultRedisScript<Long> REVOKE_SCRIPT = script("revoke-refresh-family.lua");
    /** Shared Redis connection. */
    private final StringRedisTemplate redis;

    RefreshFamilyRegistry(StringRedisTemplate template) {
        this.redis = template;
    }

    void save(String tokenKey, RefreshData data, String json, Duration ttl) {
        String familyId = data.familyId();
        Long result = redis.execute(SAVE_SCRIPT, List.of(tokenKey, PREFIX + familyId, revokedKey(familyId)),
                json, Long.toString(ttl.toMillis()), Long.toString(LEGACY_HORIZON.toMillis()));
        if (!Long.valueOf(1).equals(result)) {
            throw ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException.sessionClosed();
        }
    }

    void revoke(String familyId) {
        Long result = redis.execute(REVOKE_SCRIPT, List.of(PREFIX + familyId, revokedKey(familyId)),
                Long.toString(LEGACY_HORIZON.toMillis()), familyId);
        if (result == null) {
            throw new IllegalStateException("Family revocation was not acknowledged");
        }
    }

    private static String revokedKey(String familyId) {
        return "refresh:familia-revocada:" + familyId;
    }

    private static DefaultRedisScript<Long> script(String name) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("redis/" + name));
        script.setResultType(Long.class);
        return script;
    }
}
