package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * A fresh set of recovery codes, in clear. This is the only time they are shown.
 *
 * @param recoveryCodes the codes, {@code XXXXX-XXXXX} each
 */
public record RecoveryCodesResponse(
        @JsonProperty("recovery_codes") List<String> recoveryCodes) {

    /**
     * Hides the codes: the framework logs the objects it writes at DEBUG.
     *
     * @return a text with only how many codes there are
     */
    @Override
    public String toString() {
        return "RecoveryCodesResponse[count=" + recoveryCodes.size() + "]";
    }
}
