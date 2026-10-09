package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Phase-one login response. It carries no authentication tokens.
 * @param challengeId identifier of the second-factor challenge
 * @param message user-facing challenge instructions
 * @param maskedEmail mailbox that received the first code, masked
 * @param channel mailbox that received the first code
 * @param alternateAvailable whether a verified backup address exists
 */
@SuppressWarnings("PMD.CommentSize")
public record LoginResponse(
        @JsonProperty("challenge_id") String challengeId,
        String message,
        @JsonProperty("masked_email") String maskedEmail,
        DeliveryChannel channel,
        @JsonProperty("alternate_available") boolean alternateAvailable) { }
