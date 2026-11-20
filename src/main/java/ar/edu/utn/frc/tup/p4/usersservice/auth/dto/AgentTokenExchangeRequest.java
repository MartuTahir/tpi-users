package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * The secret to exchange. It travels in the body, not in a header, so it never meets the
 * bearer converter or a header-logging proxy.
 *
 * @param pat the personal access token
 */
@SuppressWarnings("PMD.CommentSize")
public record AgentTokenExchangeRequest(
        @NotBlank @Size(max = AgentTokenExchangeRequest.MAX_LENGTH) @JsonProperty("pat") String pat) {

    /** Longest value accepted before the format check; a secret is 53 characters. */
    public static final int MAX_LENGTH = 128;

    /**
     * Hides the secret: the framework logs the objects it reads at DEBUG.
     *
     * @return a text with no field in it
     */
    @Override
    public String toString() {
        return "AgentTokenExchangeRequest[redacted]";
    }
}
