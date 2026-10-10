package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

/**
 * Request of a new 6-digit code for a registration that stopped in
 * {@code PENDING_EMAIL}.
 *
 * @param token the magic-link token
 */
public record InvitationResendOtpRequest(@NotBlank @JsonProperty("token") String token) {
}
