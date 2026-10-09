package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * Confirms the single-use link sent to the backup mailbox.
 *
 * @param token the token from the link
 */
public record SecondaryEmailLinkRequest(
        @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{40,64}") String token) {
}
