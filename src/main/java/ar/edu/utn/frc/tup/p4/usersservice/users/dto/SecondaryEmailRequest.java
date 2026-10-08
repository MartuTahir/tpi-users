package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/**
 * Asks to store a backup address.
 *
 * @param email the personal address
 */
public record SecondaryEmailRequest(@NotBlank @Email String email) {
}
