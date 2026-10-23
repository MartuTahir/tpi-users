package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.PublicRefProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.TotpProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The reference stands for an account in a public URL: stable, opaque and reversible only here. */
class PublicRefCodecTest {

    private static final String OWN_KEY = "AAECAwQFBgcICQoLDA0ODw==";
    private static final String OTHER_KEY = "Dw4NDAsKCQgHBgUEAwIBAA==";
    private static final String TOTP_KEY = "cA90B+vnnrQCqF0o5Lr9GnwO9KR/KNye7n3CXhV6WA8=";

    private static PublicRefCodec codec(String own, String totp) {
        return new PublicRefCodec(new PublicRefProperties(own), new TotpProperties(totp, "UTN", 1));
    }

    @Test
    void theReferenceIsShortUrlSafeAndDoesNotShowTheId() {
        UUID id = UUID.randomUUID();

        String ref = codec(OWN_KEY, null).encode(id);

        assertThat(ref).hasSize(22).matches("[A-Za-z0-9_-]+");
        assertThat(ref).doesNotContain(id.toString().substring(0, 8));
    }

    @Test
    void theSameAccountAlwaysGetsTheSameReference() {
        UUID id = UUID.randomUUID();

        assertThat(codec(OWN_KEY, null).encode(id)).isEqualTo(codec(OWN_KEY, null).encode(id));
    }

    @Test
    void aReferenceGoesBackToTheAccount() {
        PublicRefCodec codec = codec(OWN_KEY, null);
        UUID id = UUID.randomUUID();

        assertThat(codec.decode(codec.encode(id))).contains(id);
    }

    @Test
    void differentAccountsGetDifferentReferences() {
        PublicRefCodec codec = codec(OWN_KEY, null);

        assertThat(codec.encode(UUID.randomUUID())).isNotEqualTo(codec.encode(UUID.randomUUID()));
    }

    @Test
    void anotherKeyDoesNotReadTheReference() {
        UUID id = UUID.randomUUID();
        String ref = codec(OWN_KEY, null).encode(id);

        assertThat(codec(OTHER_KEY, null).decode(ref)).isNotEqualTo(Optional.of(id));
    }

    @Test
    void withoutAKeyOfItsOwnItIsDerivedFromTheTotpKeyAndStaysStable() {
        UUID id = UUID.randomUUID();

        assertThat(codec(null, TOTP_KEY).encode(id)).isEqualTo(codec("", TOTP_KEY).encode(id));
        assertThat(codec(null, TOTP_KEY).encode(id)).isNotEqualTo(codec(OWN_KEY, TOTP_KEY).encode(id));
    }

    @Test
    void resolveAcceptsAUuidAndAReference() {
        PublicRefCodec codec = codec(OWN_KEY, null);
        UUID id = UUID.randomUUID();

        assertThat(codec.resolve(id.toString())).isEqualTo(id);
        assertThat(codec.resolve(codec.encode(id))).isEqualTo(id);
    }

    @Test
    void resolveAnswersTheSame404ForAnythingElse() {
        PublicRefCodec codec = codec(OWN_KEY, null);

        for (String bad : new String[] {"", "abc", "not a ref at all!!!!!!!", "x".repeat(40), null}) {
            assertThatThrownBy(() -> codec.resolve(bad)).isInstanceOf(ApiException.class);
        }
    }

    @Test
    void aMalformedOrShortKeyStopsTheStart() {
        assertThatThrownBy(() -> codec("***", null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not valid base64");
        assertThatThrownBy(() -> codec("AAEC", null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("exactly 16 bytes");
        assertThatThrownBy(() -> codec(null, null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("required");
    }
}
