package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A code is typed, copied from an app or read from a printed page, so what
 * arrives has spaces, hyphens and line breaks in places nobody planned. The
 * three requests that take a code read it the same way.
 */
class TwoFactorCodeRequestsTest {

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    private static boolean valid(Object request) {
        return VALIDATOR.validate(request).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"123456", "123 456", " 123456 ", "123456\n", "123-456", "1 2 3 4 5 6"})
    void anAppCodeIsReadWhateverSurroundsIt(String typed) {
        assertThat(valid(new TotpCodeRequest(typed))).as(typed).isTrue();
        assertThat(valid(new VerifyTwoFactorRequest("c", typed))).as(typed).isTrue();
        assertThat(valid(new TotpDisableRequest("pw", typed))).as(typed).isTrue();
        assertThat(new TotpCodeRequest(typed).code()).isEqualTo(typed.replaceAll("[\\s-]", ""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ABCDE-FGHIJ", "ABCDEFGHIJ", "ABCDE FGHIJ", "ABCDE - FGHIJ", "ABCDE  FGHIJ",
        "AB CDE FGHIJ", " abcde-fghij\n", "ABC\tDE\r\nFGHIJ"})
    void aRecoveryCodeIsReadWhateverSeparatorsItHas(String typed) {
        assertThat(valid(new VerifyTwoFactorRequest("c", typed))).as(typed).isTrue();
        assertThat(valid(new TotpDisableRequest("pw", typed))).as(typed).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "12345", "1234567", "ABCDE-FGHI", "ABCDE-FGHIJK", "ABCDE_FGHIJ", "abc"})
    void somethingThatIsNotACodeFailsValidation(String typed) {
        assertThat(valid(new VerifyTwoFactorRequest("c", typed))).as(typed).isFalse();
        assertThat(valid(new TotpDisableRequest("pw", typed))).as(typed).isFalse();
    }

    @Test
    void theRegenerateAndConfirmRequestsTakeOnlyDigits() {
        assertThat(valid(new TotpCodeRequest("ABCDE-FGHIJ"))).isFalse();
        assertThat(valid(new TotpCodeRequest("12345a"))).isFalse();
    }

    @Test
    void aMissingCodeStaysMissingSoNotBlankAnswersForIt() {
        assertThat(valid(new TotpCodeRequest(null))).isFalse();
        assertThat(valid(new VerifyTwoFactorRequest("c", null))).isFalse();
    }
}
