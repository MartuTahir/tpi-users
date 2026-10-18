package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Phase-one login response. It carries no authentication tokens.
 * @param challengeId identifier of the second-factor challenge
 * @param message user-facing challenge instructions
 * @param maskedEmail mailbox that received the first code, masked; null with TOTP
 * @param channel mailbox that received the first code; null with TOTP
 * @param alternateAvailable whether a verified backup address exists
 * @param secondFactor how the code is answered: from the mailbox or from an app
 */
@SuppressWarnings("PMD.CommentSize")
public record LoginResponse(
        @JsonProperty("challenge_id") String challengeId,
        @Schema(deprecated = true,
                description = "Deprecated: constant text that the front builds itself. Will be removed.")
        String message,
        @JsonProperty("masked_email") String maskedEmail,
        DeliveryChannel channel,
        @JsonProperty("alternate_available") boolean alternateAvailable,
        @JsonProperty("second_factor") SecondFactorMethod secondFactor) { }
