package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Where the latest login code was sent. Not a {@link LoginResponse}: this call
 * does not open a new challenge.
 *
 * @param maskedEmail the destination mailbox, masked
 * @param channel the mailbox that received this code
 * @param alternateAvailable whether a verified backup address exists
 */
public record AlternateCodeResponse(
        @JsonProperty("masked_email") String maskedEmail,
        DeliveryChannel channel,
        @JsonProperty("alternate_available") boolean alternateAvailable) {
}
