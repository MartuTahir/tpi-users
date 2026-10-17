package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.VerifyTwoFactorRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.EmergencyCodeFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** The login DTO alone accepts the separate emergency-code namespace. */
class EmergencyCodeFormatTest {

    @ParameterizedTest
    @ValueSource(strings = {"EM-23456-789AB-CDEFG-HJKMN", "em23456789abcdefghjkmn",
            "eM-23456 789ab\tcDefg\nhjkmn", "EM-PQRST-VWXYZ-23456-789AB"})
    void routingAndLoginValidationAgreeForEverySupportedPresentation(String code) {
        assertThat(EmergencyCodeFormat.accepts(code)).isTrue();
        assertThat(new VerifyTwoFactorRequest("challenge", code).code()).matches(VerifyTwoFactorRequest.CODE_FORMAT);
        assertThat(EmergencyCodeFormat.normalise(code)).matches(EmergencyCodeFormat.REGEX);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "EM234", "EM23456789ABCDEFGHJKMNP", "EM23456789ABCDEFGHJKM",
            "XX23456789ABCDEFGHJKMN", "EM03456789ABCDEFGHJKMN", "EM13456789ABCDEFGHJKMN",
            "EMI3456789ABCDEFGHJKMN", "EML3456789ABCDEFGHJKMN", "EMO3456789ABCDEFGHJKMN",
            "EM_23456_789AB_CDEFG_HJKMN"})
    void malformedEmergencyInputIsRejectedConsistently(String code) {
        assertThat(EmergencyCodeFormat.accepts(code)).isFalse();
        String normalized = new VerifyTwoFactorRequest("challenge", code).code();
        if (normalized != null) {
            assertThat(normalized).doesNotMatch(VerifyTwoFactorRequest.CODE_FORMAT);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"123456", "23456-789AB", "abcde fghij", "01234ILOOO"})
    void ordinaryLoginFormatsNeverEnterEmergencyRouting(String code) {
        assertThat(new VerifyTwoFactorRequest("challenge", code).code()).matches(VerifyTwoFactorRequest.CODE_FORMAT);
        assertThat(EmergencyCodeFormat.accepts(code)).isFalse();
    }

    @Test
    void acceptsAnEmergencyCodeWithoutChangingExistingFormats() {
        String emergency = "EM-23456-789AB-CDEFG-HJKMN";
        assertThat(new VerifyTwoFactorRequest("challenge", emergency).code())
                .matches(VerifyTwoFactorRequest.CODE_FORMAT);
        assertThat("123456").matches(VerifyTwoFactorRequest.CODE_FORMAT);
        assertThat("23456789AB").matches(VerifyTwoFactorRequest.CODE_FORMAT);
        assertThat("EM234").doesNotMatch(VerifyTwoFactorRequest.CODE_FORMAT);
        assertThat(new VerifyTwoFactorRequest("challenge", emergency).toString()).doesNotContain(emergency);
    }
}
