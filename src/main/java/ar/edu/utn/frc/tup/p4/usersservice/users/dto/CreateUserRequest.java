package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * RF-ROL-03 - creates ADMIN accounts only.
 *
 * @param firstNames the account holder's first names
 * @param lastNames the account holder's last names
 * @param email the account email
 * @param password the initial password
 */
public record CreateUserRequest(
        @NotBlank @Size(max = AccountFieldLimits.MAX_NAMES) @JsonProperty("first_names") String firstNames,
        @NotBlank @Size(max = AccountFieldLimits.MAX_NAMES) @JsonProperty("last_names") String lastNames,
        @NotBlank @Email @Size(max = AccountFieldLimits.MAX_EMAIL) String email,
        @NotBlank String password) {

    // PROFESSOR and STUDENT enter only through the whitelist plus
    // self-registration (RegistrationController): an ADMIN creating them
    // directly with a password would leave the account in PENDING_EMAIL
    // without an activation link, making it impossible to activate.
}
