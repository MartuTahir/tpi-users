package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Unit coverage for banner MIME, size and object-key rules. */
class BannerRulesTest {

    @Test
    void accepts_every_supported_type_case_insensitively() {
        assertThat(BannerRules.extensionFor(" image/JPEG ")).isEqualTo("jpg");
        assertThat(BannerRules.extensionFor("IMAGE/PNG")).isEqualTo("png");
        assertThat(BannerRules.extensionFor("image/webp")).isEqualTo("webp");
    }

    @Test
    void rejects_null_blank_and_unsupported_types() {
        for (String type : new String[] {null, "", "image/gif", "text/plain"}) {
            assertThatThrownBy(() -> BannerRules.extensionFor(type))
                    .isInstanceOfSatisfying(ApiException.class, error -> {
                        assertThat(error.getStatus().value()).isEqualTo(400);
                        assertThat(error.getType()).isEqualTo(ErrorTypes.INVALID_BANNER);
                    });
        }
    }

    @Test
    void accepts_both_size_boundaries_and_rejects_values_outside_them() {
        BannerRules.requireAllowedSize(1);
        BannerRules.requireAllowedSize(AvatarRules.MAX_BYTES);

        for (long size : new long[] {0, -1, AvatarRules.MAX_BYTES + 1}) {
            assertThatThrownBy(() -> BannerRules.requireAllowedSize(size))
                    .isInstanceOfSatisfying(ApiException.class,
                            error -> assertThat(error.getType()).isEqualTo(ErrorTypes.INVALID_BANNER));
        }
    }

    @Test
    void accepts_only_an_owned_pending_banner_and_creates_a_unique_final_key_per_attempt() {
        UUID userId = UUID.randomUUID();
        String pending = "pending/banner/" + userId + "/" + UUID.randomUUID() + ".webp";

        assertThat(BannerRules.isPendingKeyFor(userId, pending)).isTrue();
        String first = BannerRules.toFinalKey(pending);
        String second = BannerRules.toFinalKey(pending);
        assertThat(first).matches("banners/" + userId + "/[0-9a-f-]{36}\\.webp");
        assertThat(second).matches("banners/" + userId + "/[0-9a-f-]{36}\\.webp");
        assertThat(second).isNotEqualTo(first);

        assertThat(BannerRules.isPendingKeyFor(userId, null)).isFalse();
        assertThat(BannerRules.isPendingKeyFor(userId, "")).isFalse();
        assertThat(BannerRules.isPendingKeyFor(UUID.randomUUID(), pending)).isFalse();
        assertThat(BannerRules.isPendingKeyFor(userId, pending.replace(".webp", ".gif"))).isFalse();
        assertThat(BannerRules.isPendingKeyFor(userId,
                "banners/" + userId + "/" + UUID.randomUUID() + ".webp")).isFalse();
    }
}
