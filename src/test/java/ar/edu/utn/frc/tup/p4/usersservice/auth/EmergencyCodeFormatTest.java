package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.VerifyTwoFactorRequest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The login DTO alone accepts the separate emergency-code namespace. */
class EmergencyCodeFormatTest {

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
