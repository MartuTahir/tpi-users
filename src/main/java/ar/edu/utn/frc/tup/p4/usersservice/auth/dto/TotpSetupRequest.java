package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * Starts a TOTP setup. The session is not enough: the password proves that the
 * person at the keyboard is the owner and not someone holding a stolen cookie.
 *
 * @param password the current password
 */
public record TotpSetupRequest(@NotBlank String password) {

    /**
     * Hides the password: the framework logs the objects it reads at DEBUG.
     *
     * @return a text with no field in it
     */
    @Override
    public String toString() {
        return "TotpSetupRequest[redacted]";
    }
}
