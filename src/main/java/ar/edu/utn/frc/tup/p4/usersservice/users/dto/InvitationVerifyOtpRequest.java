package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

/**
 * Verification of the 6-digit code sent after registration.
 *
 * @param token the magic-link token
 * @param code the code received by e-mail
 */
public record InvitationVerifyOtpRequest(
        @NotBlank @JsonProperty("token") String token,
        @NotBlank String code) {
}
