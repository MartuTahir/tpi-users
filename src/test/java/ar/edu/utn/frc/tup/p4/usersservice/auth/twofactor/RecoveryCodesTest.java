package ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.usersservice.config.TotpProperties;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Recovery code format, normalisation and the keyed hash. */
class RecoveryCodesTest {

    private static final String KEY_A = Base64.getEncoder().encodeToString(new byte[32]);

    private static final String KEY_B = Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII));

    private static RecoveryCodes codesWith(String key) {
        return new RecoveryCodes(new TotpKeyMaterial(new TotpProperties(key, "issuer", 1)));
    }

    @Test
    void generatesTenCharactersWithoutLookAlikes() {
        RecoveryCodes codes = codesWith(KEY_A);

        for (int i = 0; i < 200; i++) {
            assertThat(codes.generate()).matches("[2-9A-HJKMNP-Z]{5}-[2-9A-HJKMNP-Z]{5}");
        }
    }

    @Test
    void generatesDifferentCodes() {
        RecoveryCodes codes = codesWith(KEY_A);
        Set<String> seen = new HashSet<>();

        for (int i = 0; i < 100; i++) {
            seen.add(codes.generate());
        }

        assertThat(seen).hasSize(100);
    }

    @Test
    void normalisesWhatTheUserTypes() {
        RecoveryCodes codes = codesWith(KEY_A);

        assertThat(codes.normalise("k7mq2-x9ptr")).isEqualTo("K7MQ2X9PTR");
        assertThat(codes.normalise("  K7MQ2 X9PTR ")).isEqualTo("K7MQ2X9PTR");
        assertThat(codes.normalise("K7MQ2X9PTR")).isEqualTo("K7MQ2X9PTR");
    }

    @Test
    void recognisesTheShapeOfACode() {
        RecoveryCodes codes = codesWith(KEY_A);

        assertThat(codes.looksLikeCode("K7MQ2-X9PTR")).isTrue();
        assertThat(codes.looksLikeCode("k7mq2x9ptr")).isTrue();
        assertThat(codes.looksLikeCode("123456")).isFalse();
        assertThat(codes.looksLikeCode("K7MQ2-X9PT")).isFalse();
        assertThat(codes.looksLikeCode("K7MQ2-X9PTI")).as("I is not in the alphabet").isFalse();
        assertThat(codes.looksLikeCode("")).isFalse();
        assertThat(codes.looksLikeCode(null)).isFalse();
    }

    @Test
    void theSameCodeInAnyFormatHashesTheSame() {
        RecoveryCodes codes = codesWith(KEY_A);

        assertThat(codes.hash("k7mq2-x9ptr")).isEqualTo(codes.hash("K7MQ2X9PTR"));
        assertThat(codes.hash("K7MQ2-X9PTR")).hasSize(64);
    }

    @Test
    void theHashIsKeyedAndNotAPlainSha256() throws Exception {
        String plain = java.util.HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest("K7MQ2X9PTR".getBytes(StandardCharsets.UTF_8)));

        assertThat(codesWith(KEY_A).hash("K7MQ2-X9PTR")).isNotEqualTo(plain);
        assertThat(codesWith(KEY_A).hash("K7MQ2-X9PTR")).isNotEqualTo(codesWith(KEY_B).hash("K7MQ2-X9PTR"));
    }
}
