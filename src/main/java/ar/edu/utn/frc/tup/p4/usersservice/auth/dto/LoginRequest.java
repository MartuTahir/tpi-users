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
}
