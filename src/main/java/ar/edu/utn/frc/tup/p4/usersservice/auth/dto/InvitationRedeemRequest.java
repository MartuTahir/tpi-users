package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import jakarta.validation.constraints.NotBlank;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Redeems an invitation link: the token read from the URL fragment plus the
 * course code the student typed.
 *
 * @param token the magic-link token
 * @param invitationCode the course code
 */
public record InvitationRedeemRequest(
        @NotBlank String token,
        @NotBlank @JsonProperty("invitation_code") String invitationCode) {
}
