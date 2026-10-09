package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Redis contract for the concurrent-session key layout and migration path. */
class SessionStoreIT extends AbstractIntegrationTest {

    private static final Duration TTL = Duration.ofMinutes(5);

    @Autowired TokenStore store;
    @Autowired StringRedisTemplate redis;

    @Test
    void a_saved_session_is_indexed_with_the_same_expiry_window() {
        UUID userId = UUID.randomUUID();
        String sid = UUID.randomUUID().toString();

        store.saveSession(userId, session(sid, "family"), TTL);

        assertThat(store.findSession(userId, sid)).isPresent();
        assertThat(redis.opsForZSet().score("sessions:" + userId, sid)).isNotNull();
        assertThat(redis.getExpire("session:" + userId + ":" + sid)).isPositive();
    }

    @Test
    void a_legacy_session_with_a_different_sid_is_not_accepted() {
        UUID userId = UUID.randomUUID();
        redis.opsForValue().set("session:" + userId, "another-sid");

        assertThat(store.findSession(userId, "requested-sid")).isEmpty();
    }

    @Test
    void refreshing_a_legacy_session_migrates_it_to_the_new_layout() {
        UUID userId = UUID.randomUUID();
        String sid = UUID.randomUUID().toString();
        String familyId = UUID.randomUUID().toString();
        redis.opsForValue().set("session:" + userId, sid);

        store.touchSession(userId, sid, familyId, TTL);

        assertThat(redis.opsForValue().get("session:" + userId)).isNull();
        TokenStore.SessionData migrated = store.findSession(userId, sid).orElseThrow();
        assertThat(migrated.familyId()).isEqualTo(familyId);
        assertThat(redis.opsForZSet().score("sessions:" + userId, sid)).isNotNull();
    }

    @Test
    void a_legacy_session_is_listed_with_unknown_timestamps_after_the_known_ones() {
        UUID userId = UUID.randomUUID();
        String legacySid = UUID.randomUUID().toString();
        String currentSid = UUID.randomUUID().toString();
        redis.opsForValue().set("session:" + userId, legacySid);
        store.saveSession(userId, session(currentSid, "family"), TTL);

        var listed = store.findSessions(userId);

        assertThat(listed).extracting(TokenStore.SessionData::sid).containsExactly(currentSid, legacySid);
        TokenStore.SessionData legacy = listed.get(1);
        assertThat(legacy.startedAt()).isNull();
        assertThat(legacy.lastUsedAt()).isNull();
    }

    @Test
    void touching_a_deleted_session_does_not_recreate_it() {
        UUID userId = UUID.randomUUID();
        String sid = UUID.randomUUID().toString();
        store.saveSession(userId, session(sid, "family"), TTL);
        store.deleteSession(userId, sid);

        store.touchSession(userId, sid, "family", TTL);

        assertThat(store.findSession(userId, sid)).isEmpty();
        assertThat(redis.opsForZSet().score("sessions:" + userId, sid)).isNull();
    }

    @Test
    void bulk_deletion_removes_all_indexed_per_session_keys() {
        UUID userId = UUID.randomUUID();
        String key = "session:" + userId + ":orphan";
        redis.opsForValue().set(key, "not-indexed");
        redis.opsForZSet().add("sessions:" + userId, "orphan", Instant.now().toEpochMilli());

        store.deleteSession(userId);

        assertThat(redis.hasKey(key)).isFalse();
        assertThat(redis.hasKey("session:" + userId)).isFalse();
    }

    private TokenStore.SessionData session(String sid, String familyId) {
        Instant now = Instant.parse("2026-10-07T00:00:00Z");
        return new TokenStore.SessionData(sid, familyId, "Mozilla/5.0 Chrome/120.0",
                "203.0.113.10", "AR", "Cordoba", now, now);
    }
}
