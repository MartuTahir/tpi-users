package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * Turns TOTP off. Holding the session is not enough: the password and a
 * second factor are both needed.
 *
 * @param password the current password
 * @param code six digits from the app, or a recovery code
 */
public record TotpDisableRequest(
        @NotBlank String password,
        @NotBlank @Pattern(regexp = VerifyTwoFactorRequest.CODE_FORMAT) String code) {

    /**
     * Trims the code, so one pasted with a trailing line break is still read.
     *
     * @param password the current password
     * @param code six digits, or a recovery code
     */
    public TotpDisableRequest {
        code = VerifyTwoFactorRequest.trimmed(code);
    }

    /**
     * Hides the password and the code: the framework logs the objects it reads
     * at DEBUG.
     *
     * @return a text with no field in it
     */
    @Override
    public String toString() {
        return "TotpDisableRequest[redacted]";
    }
}
