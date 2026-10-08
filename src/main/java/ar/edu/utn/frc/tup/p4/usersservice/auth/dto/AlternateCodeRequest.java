package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * Asks for a fresh login code on a specific mailbox of an open challenge.
 *
 * @param challengeId the challenge returned by login
 * @param channel the mailbox that should receive the new code
 */
public record AlternateCodeRequest(
        @NotBlank @JsonProperty("challenge_id") String challengeId,
        @NotNull DeliveryChannel channel) {
}
