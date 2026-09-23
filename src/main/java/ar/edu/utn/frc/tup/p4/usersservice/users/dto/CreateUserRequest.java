package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/**
 * RF-ROL-03 - creates ADMIN accounts only.
 *
 * @param firstNames the account holder's first names
 * @param lastNames the account holder's last names
 * @param email the account email
 * @param password the initial password
 */
public record CreateUserRequest(@NotBlank String firstNames, @NotBlank String lastNames,
                                  @NotBlank @Email String email, @NotBlank String password) {

    // PROFESSOR and STUDENT enter only through the whitelist plus
    // self-registration (RegistrationController): an ADMIN creating them
    // directly with a password would leave the account in PENDING_EMAIL
    // without an activation link, making it impossible to activate.
}
