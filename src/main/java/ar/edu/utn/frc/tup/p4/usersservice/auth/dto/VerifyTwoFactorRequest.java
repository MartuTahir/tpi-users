package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.TotpGenerator;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.EmergencyCodeFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record VerifyTwoFactorRequest(@NotBlank @JsonProperty("challenge_id") String challengeId,
                                    @NotBlank @Pattern(regexp = VerifyTwoFactorRequest.CODE_FORMAT) String code) {

    /**
     * What is left of a code once {@link #tidy} has run: six digits, or ten
     * letters or digits of a recovery code, or a prefixed emergency code.
     */
    public static final String CODE_FORMAT = TotpGenerator.CODE_REGEX + "|[A-Za-z0-9]{10}"
            + "|" + EmergencyCodeFormat.REGEX;

    /** What is dropped from a pasted code: hyphens and any whitespace. */
    private static final java.util.regex.Pattern SEPARATORS = java.util.regex.Pattern.compile("[\\s-]");

    /**
     * Tidies the code, so one pasted as it is printed is still read.
     *
     * @param challengeId the open challenge
     * @param code six digits, or a recovery code
     */
    public VerifyTwoFactorRequest {
        code = tidy(code);
    }

    /**
     * Drops the hyphens and whitespace of a code, wherever they are: an app
     * shows {@code 123 456}, a recovery code is {@code XXXXX-XXXXX}, a paste adds
     * line breaks. A {@code null} stays {@code null} for {@code @NotBlank}.
     *
     * @param code what the client sent
     * @return the code without separators
     */
    public static String tidy(String code) {
        return code == null ? null : SEPARATORS.matcher(code).replaceAll("");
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
