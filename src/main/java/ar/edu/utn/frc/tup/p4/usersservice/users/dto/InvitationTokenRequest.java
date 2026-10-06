package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

/**
 * Body of the invitation endpoints that only carry the magic-link token. The
 * explicit annotation documents the snake_case rule of every new HTTP DTO.
 *
 * @param token the token read from the URL fragment
 */
public record InvitationTokenRequest(@NotBlank @JsonProperty("token") String token) {
}
