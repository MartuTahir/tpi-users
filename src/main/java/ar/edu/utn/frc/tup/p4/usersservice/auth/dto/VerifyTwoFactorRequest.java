package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record VerifyTwoFactorRequest(@NotBlank @JsonProperty("challenge_id") String challengeId,
                                    @NotBlank @Pattern(regexp = VerifyTwoFactorRequest.CODE_FORMAT) String code) {

    /**
     * Six digits, or a recovery code with a hyphen, a space or nothing between
     * its halves: it is typed or pasted from a printed page, and the service
     * normalises it afterwards.
     */
    public static final String CODE_FORMAT = "\\d{6}|[A-Za-z0-9]{5}[\\s-]?[A-Za-z0-9]{5}";

    /**
     * Trims the code, so one pasted with a trailing line break is still read.
     *
     * @param challengeId the open challenge
     * @param code six digits, or a recovery code
     */
    public VerifyTwoFactorRequest {
        code = trimmed(code);
    }

    /**
     * Strips the whitespace around a code. A {@code null} stays {@code null}
     * so that {@code @NotBlank} answers for it.
     *
     * @param code what the client sent
     * @return the code without surrounding whitespace
     */
    public static String trimmed(String code) {
        return code == null ? null : code.strip();
    }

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
