package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/**
 * Credentials submitted for a person login.
 *
 * @param email the account email
 * @param password the account password
 * @param forceChallenge when true the trusted-device cookie is ignored and the second factor
 *                       is asked in live (DEC-56); the admin-removal and emergency-code flows send it
 */
@SuppressWarnings("PMD.CommentSize")
public record LoginRequest(@NotBlank @Email String email, @NotBlank String password,
                           @JsonProperty("force_challenge") Boolean forceChallenge) {

    /**
     * A login that does not force the challenge.
     *
     * @param mail the account email
     * @param secret the account password
     */
    public LoginRequest(String mail, String secret) {
        this(mail, secret, null);
    }

    /**
     * @return whether the caller demands the second factor in live
     */
    @JsonIgnore
    public boolean forced() {
        return Boolean.TRUE.equals(forceChallenge);
    }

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
