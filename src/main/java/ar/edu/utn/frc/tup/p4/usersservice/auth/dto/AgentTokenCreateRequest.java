package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.AgentPersonalAccessToken;
import ar.edu.utn.frc.tup.p4.usersservice.config.AgentProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Request to create an agent personal access token. The password and the second factor in
 * the request are the step-up: holding the session is not enough.
 *
 * @param label name the owner recognises the token by
 * @param clientId agent client, for example {@code claude-code}
 * @param scopes requested agent scopes
 * @param expiresInDays lifetime in days, or absent for the default
 * @param currentPassword the owner's password
 * @param code six-digit app code or recovery code; required when the account has TOTP
 */
@SuppressWarnings("PMD.CommentSize")
public record AgentTokenCreateRequest(
        @NotBlank @Size(max = AgentPersonalAccessToken.LABEL_LENGTH) @JsonProperty("label") String label,
        @NotBlank @Pattern(regexp = AgentTokenCreateRequest.CLIENT_ID_FORMAT)
        @JsonProperty("client_id") String clientId,
        @NotEmpty @JsonProperty("scopes") List<@NotBlank String> scopes,
        @Min(1) @Max(AgentProperties.MAX_DAYS_CEILING) @JsonProperty("expires_in_days") Integer expiresInDays,
        @NotBlank @JsonProperty("current_password") String currentPassword,
        @Pattern(regexp = VerifyTwoFactorRequest.CODE_FORMAT) @JsonProperty("code") String code) {

    /** What an agent client id may look like; the gateway checks the same expression. */
    public static final String CLIENT_ID_FORMAT = "^[a-z0-9][a-z0-9._-]{0,63}$";

    /**
     * Tidies the code, so one pasted as it is printed is still read, and a blank one counts as absent.
     *
     * @param label name the owner recognises the token by
     * @param clientId agent client
     * @param scopes requested scopes
     * @param expiresInDays lifetime in days, or null
     * @param currentPassword the owner's password
     * @param code app code or recovery code, or null
     */
    @SuppressWarnings("PMD.NullAssignment") // An empty code is the same as no code.
    public AgentTokenCreateRequest {
        code = VerifyTwoFactorRequest.tidy(code);
        if (code != null && code.isEmpty()) {
            code = null;
        }
    }

    /**
     * Hides the password and the code: the framework logs the objects it reads at DEBUG.
     *
     * @return a text with no field in it
     */
    @Override
    public String toString() {
        return "AgentTokenCreateRequest[redacted]";
    }
}
