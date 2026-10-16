package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/**
 * Credentials submitted for a person login.
 *
 * @param email the account email
 * @param password the account password
 */
public record LoginRequest(@NotBlank @Email String email, @NotBlank String password) {

    /**
     * Hides the password: Spring MVC prints the objects it reads at DEBUG, and
     * a record's own text lists every field.
     *
     * @return the email and a placeholder for the password
     */
    @Override
    public String toString() {
        return "LoginRequest[email=" + email + ", password=<redacted>]";
    }
}
