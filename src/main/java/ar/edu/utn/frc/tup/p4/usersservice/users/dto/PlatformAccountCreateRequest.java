package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Data needed to bootstrap a platform account with a forced password change.
 *
 * @param firstNames account holder's first names
 * @param lastNames account holder's last names
 * @param email account email address
 */
public record PlatformAccountCreateRequest(
        @NotBlank @Size(max = MAX_NAME_LENGTH) @JsonProperty("first_names") String firstNames,
        @NotBlank @Size(max = MAX_NAME_LENGTH) @JsonProperty("last_names") String lastNames,
        @NotBlank @Email @Size(max = MAX_EMAIL_LENGTH) @JsonProperty("email") String email) {

    /** Maximum first-name or last-name length. */
    static final int MAX_NAME_LENGTH = 100;
    /** Maximum email address length. */
    static final int MAX_EMAIL_LENGTH = 255;
}
