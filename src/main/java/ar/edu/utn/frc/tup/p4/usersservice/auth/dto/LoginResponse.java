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
 * @param rememberDeviceAllowed whether the verification screen may offer to remember the device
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
        @JsonProperty("second_factor") SecondFactorMethod secondFactor,
        @Schema(description = "DEC-56: whether the screen may offer to remember this device (the limit is above 0 "
                + "and no forced password change is pending).")
        @JsonProperty("remember_device_allowed") boolean rememberDeviceAllowed) {

    /**
     * A response that does not offer to remember the device.
     *
     * @param id identifier of the second-factor challenge
     * @param text user-facing challenge instructions
     * @param masked mailbox that received the first code, masked; null with TOTP
     * @param via mailbox that received the first code; null with TOTP
     * @param alternate whether a verified backup address exists
     * @param method how the code is answered
     */
    public LoginResponse(String id, String text, String masked, DeliveryChannel via,
                         boolean alternate, SecondFactorMethod method) {
        this(id, text, masked, via, alternate, method, false);
    }
}
