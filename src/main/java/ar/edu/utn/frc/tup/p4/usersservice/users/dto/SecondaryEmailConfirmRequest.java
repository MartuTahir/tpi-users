package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * Confirms the institutional code for a backup address that is not saved yet.
 *
 * @param email the address that was requested
 * @param code the six-digit code sent to the institutional mailbox
 */
public record SecondaryEmailConfirmRequest(
        @NotBlank @Email String email,
        @NotBlank @Pattern(regexp = "\\d{6}") String code) {
}
