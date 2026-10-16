package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Where a user stands with TOTP.
 *
 * @param enabled whether login asks for a code from the app
 * @param pending whether a setup is waiting for its first code
 * @param recoveryCodesRemaining how many recovery codes can still be used
 */
public record TotpStatusResponse(
        boolean enabled,
        boolean pending,
        @JsonProperty("recovery_codes_remaining") long recoveryCodesRemaining) { }
