package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * A second factor for an action that needs one. The shape allows a recovery
 * code too; the action decides whether it accepts one.
 *
 * @param code six digits, or a recovery code with or without its hyphen
 */
public record TotpProofRequest(
        @NotBlank @Pattern(regexp = VerifyTwoFactorRequest.CODE_FORMAT) String code) {

    /**
     * Hides the code: the framework logs the objects it reads at DEBUG.
     *
     * @return a text with no field in it
     */
    @Override
    public String toString() {
        return "TotpProofRequest[redacted]";
    }
}
