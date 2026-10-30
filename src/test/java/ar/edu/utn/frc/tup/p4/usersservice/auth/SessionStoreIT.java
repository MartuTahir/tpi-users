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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Redis contract for the current indexed-session key layout. */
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
    void refreshing_a_legacy_session_does_not_migrate_or_accept_it() {
        UUID userId = UUID.randomUUID();
        String sid = UUID.randomUUID().toString();
        String familyId = UUID.randomUUID().toString();
        redis.opsForValue().set("session:" + userId, sid);

        store.touchSession(userId, sid, familyId, TTL);

        assertThat(redis.opsForValue().get("session:" + userId)).isEqualTo(sid);
        assertThat(store.findSession(userId, sid)).isEmpty();
        assertThat(redis.opsForZSet().score("sessions:" + userId, sid)).isNull();
    }

    @Test
    void a_legacy_session_is_not_listed_after_the_session_format_cut() {
        UUID userId = UUID.randomUUID();
        String legacySid = UUID.randomUUID().toString();
        String currentSid = UUID.randomUUID().toString();
        redis.opsForValue().set("session:" + userId, legacySid);
        store.saveSession(userId, session(currentSid, "family"), TTL);

        var listed = store.findSessions(userId);

        assertThat(listed).extracting(TokenStore.SessionData::sid).containsExactly(currentSid);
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
    void replacing_a_browser_session_revokes_its_refresh_family_and_removes_its_sid() {
        UUID userId = UUID.randomUUID();
        String sid = UUID.randomUUID().toString();
        String familyId = UUID.randomUUID().toString();
        store.saveSession(userId, session(sid, familyId), TTL);
        store.saveRefresh("browser-jti", new TokenStore.RefreshData(userId, sid, familyId), TTL);

        store.revokeSessionAndFamily(userId, sid);

        assertThat(store.findSession(userId, sid)).isEmpty();
        assertThat(store.isFamilyRevoked(familyId)).isTrue();
    }

    @Test
    void unknown_sql_owner_cannot_trigger_global_redis_deletion() {
        UUID userId = UUID.randomUUID();
        String key = "session:" + userId + ":orphan";
        redis.opsForValue().set(key, "not-indexed");
        redis.opsForZSet().add("sessions:" + userId, "orphan", Instant.now().toEpochMilli());

        assertThatThrownBy(() -> store.deleteSession(userId)).isInstanceOf(RuntimeException.class);

        assertThat(redis.hasKey(key)).isTrue();
        assertThat(redis.hasKey("session:" + userId)).isFalse();
    }

    private TokenStore.SessionData session(String sid, String familyId) {
        Instant now = Instant.parse("2026-10-07T00:00:00Z");
        return new TokenStore.SessionData(sid, familyId, "Mozilla/5.0 Chrome/120.0",
                "203.0.113.10", "AR", "Cordoba", now, now, 0L);
    }
}
