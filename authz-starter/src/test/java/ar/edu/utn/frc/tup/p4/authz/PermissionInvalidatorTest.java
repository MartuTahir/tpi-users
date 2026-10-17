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

    @Test void userEnvelopeEvictsOnlyTargetAndIsIdempotent() {
        prime();
        String message = envelope("PERMISSIONS_CHANGED", "{\"scope\":\"user\",\"user_id\":\"" + USER + "\",\"organization_id\":\"" + ORG + "\"}");
        invalidator.acceptEnvelope(message);
        invalidator.acceptEnvelope(message);
        assertThat(cache.size()).isEqualTo(1);
        assertThat(cache.get(OTHER_USER, ORG).source()).isEqualTo("cache");
        assertThat(cache.get(USER, ORG).source()).isEqualTo("users");
    }
    @ParameterizedTest @ValueSource(strings = {"pack", "organization", "all"})
    void broadEnvelopesEvictEveryUser(String scope) {
        prime();
        invalidator.acceptEnvelope(envelope("PERMISSIONS_CHANGED", "{\"scope\":\"" + scope
                + "\",\"organization_id\":\"" + ORG + "\",\"pack_id\":\"" + OTHER_ORG + "\"}"));
        assertThat(cache.size()).isZero();
    }
    @Test void unrelatedEnvelopeDoesNotInspectScopeOrEvictAnyUser() {
        prime();
        invalidator.acceptEnvelope(envelope("ACCOUNT_UPDATED", "{\"scope\":\"all\"}"));
        invalidator.acceptEnvelope(envelope("ACCOUNT_CREATED", "null"));
        assertThat(cache.size()).isEqualTo(2);
        assertThat(cache.get(USER, ORG).source()).isEqualTo("cache");
        assertThat(cache.get(OTHER_USER, ORG).source()).isEqualTo("cache");
    }
    @Test void camelCaseDiscriminatorIsInvalidAndNeverAppliesSelectiveInvalidation() {
        prime();
        invalidator.acceptEnvelope(envelope("PERMISSIONS_CHANGED", "{\"scope\":\"user\",\"user_id\":\"" + USER + "\"}")
                .replace("event_type", "eventType"));
        // Missing canonical discriminator invokes the safe invalid-envelope policy, not user scope.
        assertThat(cache.size()).isZero();
    }
    @ParameterizedTest @ValueSource(strings = {"{}", "null", "[]", "{\"event_type\":null}",
            "{\"event_type\":42}", "{\"event_type\":\"\"}", "{\"event_type\":\"bad type\"}", "private invalid JSON"})
    void invalidEnvelopeConservativelyClearsWithoutThrowing(String message) {
        prime();
        assertThatCode(() -> invalidator.acceptEnvelope(message)).doesNotThrowAnyException();
        assertThat(cache.size()).isZero();
    }
    @ParameterizedTest @ValueSource(strings = {"null", "{}", "{\"scope\":\"unknown\"}", "{\"scope\":\"user\"}",
            "{\"scope\":\"user\",\"user_id\":\"invalid\"}"})
    void malformedPermissionPayloadConservativelyClears(String payload) {
        prime();
        invalidator.acceptEnvelope(envelope("PERMISSIONS_CHANGED", payload));
        assertThat(cache.size()).isZero();
    }
    @Test void standalonePayloadStillSupportsSelectiveInvalidation() {
        prime();
        invalidator.acceptPayload(JsonMapper.builder().build().readTree("{\"scope\":\"user\",\"user_id\":\"" + USER + "\"}"));
        assertThat(cache.size()).isEqualTo(1);
        assertThat(cache.get(OTHER_USER, ORG).source()).isEqualTo("cache");
    }
    private void prime() { cache.get(USER, ORG); cache.get(OTHER_USER, ORG); }
    private static String envelope(String eventType, String payload) {
        return """
                {"event_id":"44444444-4444-4444-8444-444444444444","event_type":"%s","event_version":1,
                 "timestamp":"2026-10-16T12:00:00Z","producer":"tema-01-users-service","payload":%s}
                """.formatted(eventType, payload);
    }
}
