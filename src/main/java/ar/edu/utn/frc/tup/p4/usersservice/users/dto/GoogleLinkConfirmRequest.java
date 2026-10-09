package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * Confirms the institutional code for a Google account that is not linked yet.
 *
 * @param code the six-digit code sent to the institutional mailbox
 */
public record GoogleLinkConfirmRequest(@NotBlank @Pattern(regexp = "\\d{6}") String code) {
}
