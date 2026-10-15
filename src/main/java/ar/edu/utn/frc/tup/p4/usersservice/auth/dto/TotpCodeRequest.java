package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.TotpGenerator;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * A code from the authenticator app.
 *
 * @param code the six digits the app shows
 */
public record TotpCodeRequest(@NotBlank @Pattern(regexp = TotpGenerator.CODE_REGEX) String code) {

    /**
     * Tidies the code, so "123 456" as the app shows it is still read.
     *
     * @param code the digits the app shows
     */
    public TotpCodeRequest {
        code = VerifyTwoFactorRequest.tidy(code);
    }

    /**
     * Hides the code: the framework logs the objects it reads at DEBUG.
     *
     * @return a text with no field in it
     */
    @Override
    public String toString() {
        return "TotpCodeRequest[redacted]";
    }
}
