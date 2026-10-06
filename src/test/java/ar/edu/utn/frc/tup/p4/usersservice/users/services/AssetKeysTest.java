package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Verifies service-prefix ownership and hash validation. */
class AssetKeysTest {

    private static final String UUID_VALUE = "123e4567-e89b-12d3-a456-426614174000";
    private static final String HASH = "a".repeat(64);

    @Test
    void normalizesSafeServiceIdsAndBuildsOwnedKeys() {
        assertThat(AssetKeys.normalizeServiceId("Roadmap-Service")).isEqualTo("roadmap-service");
        String key = AssetKeys.pendingKey("roadmap-service", UUID.fromString(UUID_VALUE));
        AssetKeys.requireOwnPendingKey("roadmap-service", key);
        assertThat(AssetKeys.finalKey(HASH)).isEqualTo("assets/" + HASH);
    }

    @Test
    void rejectsTraversalAndOtherServiceKeys() {
        assertThatThrownBy(() -> AssetKeys.normalizeServiceId("../other"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> AssetKeys.requireOwnPendingKey("roadmap-service",
                "pending/other-service/" + UUID_VALUE)).isInstanceOf(ApiException.class);
        assertThat(AssetKeys.isHash(HASH)).isTrue();
        assertThat(AssetKeys.isHash(HASH.toUpperCase())).isFalse();
    }
}
