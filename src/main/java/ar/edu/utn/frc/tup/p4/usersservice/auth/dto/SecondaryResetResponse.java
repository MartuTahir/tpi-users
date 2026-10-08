package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Result of asking for the password reset on the backup mailbox.
 *
 * @param sent whether a message was sent
 * @param maskedEmail the destination, present only when {@code sent} is true
 */
public record SecondaryResetResponse(
        boolean sent,
        @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("masked_email") String maskedEmail) {

    /**
     * @return a response that reveals nothing about the account
     */
    public static SecondaryResetResponse notSent() {
        return new SecondaryResetResponse(false, null);
    }
}
