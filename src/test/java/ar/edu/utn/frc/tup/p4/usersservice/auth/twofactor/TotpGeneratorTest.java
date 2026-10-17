package ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/** RFC 6238 vectors plus the window and URI behaviour around them. */
class TotpGeneratorTest {

    @Test
    void theCodeIsAsciiWhateverTheDefaultLocale() {
        Locale before = Locale.getDefault();
        try {
            for (String tag : new String[] {"ar-EG-u-nu-arab", "hi-IN-u-nu-deva", "fa-IR"}) {
                Locale.setDefault(Locale.forLanguageTag(tag));
                assertThat(TotpGenerator.code(RFC_SECRET, TotpGenerator.step(Instant.ofEpochSecond(1_111_111_109L))))
                        .as("under %s", tag).isEqualTo("081804");
            }
        } finally {
            Locale.setDefault(before);
        }
    }

    /** The SHA-1 test secret of RFC 6238, appendix B. */
    private static final byte[] RFC_SECRET = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);

    @Test
    void producesTheRfc6238SixDigitCodes() {
        // The RFC lists eight digits; six is the same value modulo 10^6.
        Map<Long, String> expected = Map.of(
                59L, "287082",
                1_111_111_109L, "081804",
                1_111_111_111L, "050471",
                1_234_567_890L, "005924",
                2_000_000_000L, "279037",
                20_000_000_000L, "353130");

        expected.forEach((seconds, code) ->
                assertThat(TotpGenerator.code(RFC_SECRET, TotpGenerator.step(Instant.ofEpochSecond(seconds))))
                        .as("code at %s s", seconds)
                        .isEqualTo(code));
    }

    @Test
    void acceptsTheCurrentStepAndOneOnEachSide() {
        Instant now = Instant.ofEpochSecond(1_111_111_111L);
        long current = TotpGenerator.step(now);

        for (long offset : new long[] {-1, 0, 1}) {
            String code = TotpGenerator.code(RFC_SECRET, current + offset);
            assertThat(TotpGenerator.match(RFC_SECRET, code, now, 1))
                    .as("offset %s", offset)
                    .isEqualTo(OptionalLong.of(current + offset));
        }
    }

    @Test
    void rejectsTwoStepsAway() {
        Instant now = Instant.ofEpochSecond(1_111_111_111L);
        long current = TotpGenerator.step(now);

        for (long offset : new long[] {-2, 2}) {
            String code = TotpGenerator.code(RFC_SECRET, current + offset);
            assertThat(TotpGenerator.match(RFC_SECRET, code, now, 1)).as("offset %s", offset).isEmpty();
        }
    }

    @Test
    void rejectsAnythingThatIsNotSixDigits() {
        Instant now = Instant.ofEpochSecond(59);

        assertThat(TotpGenerator.match(RFC_SECRET, null, now, 1)).isEmpty();
        assertThat(TotpGenerator.match(RFC_SECRET, "", now, 1)).isEmpty();
        assertThat(TotpGenerator.match(RFC_SECRET, "12345", now, 1)).isEmpty();
        assertThat(TotpGenerator.match(RFC_SECRET, "1234567", now, 1)).isEmpty();
        assertThat(TotpGenerator.match(RFC_SECRET, "28708a", now, 1)).isEmpty();
    }

    @Test
    void doesNotGoBelowStepZeroNearTheEpoch() {
        String stepZero = TotpGenerator.code(RFC_SECRET, 0);
        assertThat(TotpGenerator.match(RFC_SECRET, stepZero, Instant.ofEpochSecond(0), 1))
                .isEqualTo(OptionalLong.of(0));
    }

    @Test
    void encodesBase32LikeRfc4648() {
        // RFC 4648 section 10 vectors, without padding.
        assertThat(TotpGenerator.base32(new byte[0])).isEmpty();
        assertThat(TotpGenerator.base32("f".getBytes(StandardCharsets.US_ASCII))).isEqualTo("MY");
        assertThat(TotpGenerator.base32("fo".getBytes(StandardCharsets.US_ASCII))).isEqualTo("MZXQ");
        assertThat(TotpGenerator.base32("foo".getBytes(StandardCharsets.US_ASCII))).isEqualTo("MZXW6");
        assertThat(TotpGenerator.base32("foob".getBytes(StandardCharsets.US_ASCII))).isEqualTo("MZXW6YQ");
        assertThat(TotpGenerator.base32("fooba".getBytes(StandardCharsets.US_ASCII))).isEqualTo("MZXW6YTB");
        assertThat(TotpGenerator.base32("foobar".getBytes(StandardCharsets.US_ASCII))).isEqualTo("MZXW6YTBOI");
        assertThat(TotpGenerator.base32(RFC_SECRET)).isEqualTo("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ");
    }

    @Test
    void generatesTwentyRandomBytes() {
        byte[] first = TotpGenerator.generateSecret();
        byte[] second = TotpGenerator.generateSecret();

        assertThat(first).hasSize(20);
        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void buildsTheOtpauthUriWithEncodedLabels() {
        String uri = TotpGenerator.otpauthUri("UTN FRC TUP", "ana+1@frc.utn.edu.ar", "GEZDGNBV");

        assertThat(uri).isEqualTo("otpauth://totp/UTN%20FRC%20TUP:ana%2B1%40frc.utn.edu.ar"
                + "?secret=GEZDGNBV&issuer=UTN%20FRC%20TUP&algorithm=SHA1&digits=6&period=30");
    }
}
