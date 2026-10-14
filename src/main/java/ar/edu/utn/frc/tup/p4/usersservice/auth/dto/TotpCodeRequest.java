package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * A code from the authenticator app.
 *
 * @param code the six digits the app shows
 */
public record TotpCodeRequest(@NotBlank @Pattern(regexp = "\\d{6}") String code) {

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
