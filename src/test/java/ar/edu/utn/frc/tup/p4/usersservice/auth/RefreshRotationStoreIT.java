package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore.RefreshData;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore.RotationResult;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** Contract of {@link TokenStore#rotateRefresh} against a real Redis. */
class RefreshRotationStoreIT extends AbstractIntegrationTest {

    /** Lifetime given to the refresh token and to its rotated marker. */
    private static final Duration TTL = Duration.ofMinutes(5);

    @Autowired TokenStore store;
    @Autowired StringRedisTemplate redis;

    private RefreshData save(String jti) {
        RefreshData data = new RefreshData(UUID.randomUUID(), UUID.randomUUID().toString(),
                UUID.randomUUID().toString());
        store.saveRefresh(jti, data, TTL);
        return data;
    }

    @Test
    void the_first_rotation_consumes_the_token_and_returns_its_data() {
        String jti = UUID.randomUUID().toString();
        RefreshData data = save(jti);

        RotationResult result = store.rotateRefresh(jti, TTL);

        assertThat(result).isEqualTo(new RotationResult.Rotated(data));
        assertThat(store.refresh(jti)).isEmpty();
    }

    @Test
    void the_second_rotation_of_the_same_token_reports_reuse_with_its_family() {
        String jti = UUID.randomUUID().toString();
        RefreshData data = save(jti);
        store.rotateRefresh(jti, TTL);

        RotationResult result = store.rotateRefresh(jti, TTL);

        assertThat(result).isEqualTo(new RotationResult.Reused(data.familyId()));
    }

    @Test
    void an_unknown_token_is_reported_as_unknown() {
        RotationResult result = store.rotateRefresh(UUID.randomUUID().toString(), TTL);

        assertThat(result).isEqualTo(new RotationResult.Unknown());
    }

    @Test
    void the_rotated_marker_expires_with_the_given_ttl() {
        String jti = UUID.randomUUID().toString();
        save(jti);

        store.rotateRefresh(jti, TTL);

        assertThat(redis.getExpire("rotado:refresh:" + jti, TimeUnit.SECONDS))
                .isPositive().isLessThanOrEqualTo(TTL.toSeconds());
    }

    @Test
    void a_crafted_jti_cannot_read_the_marker_as_a_refresh_token() {
        String jti = UUID.randomUUID().toString();
        save(jti);
        store.rotateRefresh(jti, TTL);

        // "rotado:<jti>" must not resolve to the marker: it would be read as JSON.
        assertThat(store.rotateRefresh("rotado:" + jti, TTL)).isEqualTo(new RotationResult.Unknown());
    }
}
