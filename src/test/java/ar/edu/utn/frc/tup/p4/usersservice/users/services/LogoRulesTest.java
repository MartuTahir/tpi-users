package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class LogoRulesTest {

    private static final UUID ACTOR = UUID.randomUUID();
    private static final UUID ORG = UUID.randomUUID();
    private static final String NAME = UUID.randomUUID() + ".png";

    @Test
    void the_ceiling_is_two_mebibytes_and_reports_the_logo_code() {
        assertThat(LogoRules.MAX_BYTES).isEqualTo(2_097_152L);
        LogoRules.requireAllowedSize(LogoRules.MAX_BYTES);

        for (long size : new long[] {0, LogoRules.MAX_BYTES + 1}) {
            ApiException error = catchThrowableOfType(ApiException.class, () -> LogoRules.requireAllowedSize(size));
            assertThat(error.getCode()).isEqualTo(UsersErrorCode.USERS_INVALID_LOGO);
            assertThat(error.getMessage()).isEqualTo("The logo must be between 1 byte and 2 MB.");
            assertThat(error.getParams()).containsEntry("reason", "SIZE_OUT_OF_RANGE")
                    .containsEntry("max", LogoRules.MAX_BYTES);
        }
    }

    @Test
    void only_jpeg_png_and_webp_are_allowed() {
        assertThat(LogoRules.extensionFor("image/jpeg")).isEqualTo("jpg");
        assertThat(LogoRules.extensionFor(" IMAGE/PNG ")).isEqualTo("png");
        assertThat(LogoRules.extensionFor("image/webp")).isEqualTo("webp");
        for (String bad : new String[] {"image/svg+xml", "image/gif", "text/html", null}) {
            ApiException error = catchThrowableOfType(ApiException.class, () -> LogoRules.extensionFor(bad));
            assertThat(error.getCode()).isEqualTo(UsersErrorCode.USERS_INVALID_LOGO);
        }
    }

    @Test
    void a_pending_key_belongs_to_exactly_one_actor() {
        String key = LogoRules.PENDING_PREFIX + ACTOR + "/" + NAME;

        assertThat(key).isEqualTo("pending/organizations/" + ACTOR + "/" + NAME);
        assertThat(LogoRules.isPendingKeyFor(ACTOR, key)).isTrue();
        assertThat(LogoRules.isPendingKeyFor(UUID.randomUUID(), key)).isFalse();
        assertThat(LogoRules.isPendingKeyFor(ACTOR, null)).isFalse();
        assertThat(LogoRules.isPendingKeyFor(ACTOR, key + "/../x")).isFalse();
        assertThat(LogoRules.isPendingKeyFor(ACTOR, "pending/" + ACTOR + "/" + NAME)).isFalse();
        assertThat(LogoRules.isPendingKeyFor(ACTOR, "pending/organizations/" + ACTOR + "/a.svg")).isFalse();
    }

    @Test
    void keys_with_a_uuid_shaped_but_not_canonical_name_are_rejected() {
        String lookalike = "0".repeat(36);
        assertThat(LogoRules.isPendingKeyFor(ACTOR, LogoRules.PENDING_PREFIX + ACTOR + "/" + lookalike + ".png"))
                .isFalse();
        assertThat(LogoRules.isPendingKeyFor(ACTOR, LogoRules.PENDING_PREFIX + ACTOR + "/1-1-1-1-1.png")).isFalse();
        assertThat(LogoRules.versionOf("organizations/" + ORG + "/logo-" + lookalike + ".png")).isNull();
        assertThat(LogoRules.versionOf("organizations/not-a-uuid/logo-" + UUID.randomUUID() + ".png")).isNull();
        assertThat(LogoRules.versionOf("organizations/" + ORG + "/logo-" + UUID.randomUUID() + ".svg")).isNull();
        assertThat(LogoRules.versionOf("organizations/" + ORG + "/x/logo-" + UUID.randomUUID() + ".png")).isNull();
    }

    @Test
    void the_final_key_is_unique_per_logo_and_exposes_its_version() {
        String pending = LogoRules.PENDING_PREFIX + ACTOR + "/" + NAME;

        String first = LogoRules.toFinalKey(pending, ORG);
        String second = LogoRules.toFinalKey(pending, ORG);

        assertThat(first).matches("organizations/" + ORG + "/logo-[0-9a-f-]{36}[.]png").isNotEqualTo(second);
        String version = LogoRules.versionOf(first);
        assertThat(UUID.fromString(version)).isNotNull();
        assertThat(first).contains("logo-" + version + ".png");
        assertThat(LogoRules.versionOf(null)).isNull();
        assertThat(LogoRules.versionOf("garbage")).isNull();
    }
}
