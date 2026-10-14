package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record VerifyTwoFactorRequest(@NotBlank @JsonProperty("challenge_id") String challengeId,
                                    @NotBlank @Pattern(regexp = VerifyTwoFactorRequest.CODE_FORMAT) String code) {

    /** Six digits, or a recovery code with or without its hyphen. */
    public static final String CODE_FORMAT = "\\d{6}|[A-Za-z0-9]{5}-?[A-Za-z0-9]{5}";

    /**
     * Hides the code: it may be a recovery code, and the framework logs the
     * objects it reads at DEBUG.
     *
     * @return a text with no field in it
     */
    @Override
    public String toString() {
        return "VerifyTwoFactorRequest[redacted]";
    }
}
