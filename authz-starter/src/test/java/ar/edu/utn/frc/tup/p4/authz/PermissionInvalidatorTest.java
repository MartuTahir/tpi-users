package ar.edu.utn.frc.tup.p4.authz;

import static ar.edu.utn.frc.tup.p4.authz.TestFixtures.*;
import static org.assertj.core.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class PermissionInvalidatorTest {
    final PermissionCache cache = new PermissionCache(TestFixtures::snapshot, new MutableClock(), new AuthzProperties.Cache());
    final PermissionInvalidator invalidator = new PermissionInvalidator(cache);
    final JsonMapper json = JsonMapper.builder().build();

    @Test void userScopeEvictsOnlyTargetAndIsIdempotent() {
        cache.get(USER);
        cache.get(OTHER_USER);
        var payload = json.readTree("{\"scope\":\"user\",\"user_id\":\"" + USER + "\"}");
        invalidator.acceptPayload(payload);
        invalidator.acceptPayload(payload);
        assertThat(cache.get(OTHER_USER).source()).isEqualTo("cache");
        assertThat(cache.get(USER).source()).isEqualTo("users");
    }
    @ParameterizedTest @ValueSource(strings = {"pack", "organization", "all"})
    void broadScopesEvictEveryUser(String scope) {
        cache.get(USER);
        cache.get(OTHER_USER);
        invalidator.acceptEnvelope("{\"eventType\":\"PERMISSIONS_CHANGED\",\"payload\":{\"scope\":\"" + scope + "\"}}");
        assertThat(cache.size()).isZero();
    }
    @Test void unrelatedEventDoesNotEvict() {
        cache.get(USER);
        invalidator.acceptEnvelope("{\"eventType\":\"ACCOUNT_UPDATED\",\"payload\":{}}");
        assertThat(cache.size()).isEqualTo(1);
    }
    @Test void malformedPermissionEventConservativelyClearsWithoutThrowing() {
        cache.get(USER);
        invalidator.acceptEnvelope("{\"eventType\":\"PERMISSIONS_CHANGED\",\"payload\":{\"scope\":\"user\"}}");
        assertThat(cache.size()).isZero();
        cache.get(USER);
        invalidator.acceptPayload(json.readTree("{\"scope\":\"unknown\"}"));
        assertThat(cache.size()).isZero();
        cache.get(USER);
        invalidator.acceptEnvelope("invalid JSON with private contents");
        assertThat(cache.size()).isZero();
    }
}
