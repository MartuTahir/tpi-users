package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.UUID;

/**
 * The short-lived agent JWT and the metadata a client needs to cache it.
 *
 * @param accessToken the compact signed token
 * @param tokenType the bearer token type
 * @param expiresAt the exact signed expiration
 * @param jti the unique token identifier
 * @param patId the personal access token it was issued for
 * @param scope the space-separated scopes it carries
 */
@SuppressWarnings("PMD.CommentSize")
public record AgentTokenExchangeResponse(
        @JsonProperty("access_token") String accessToken,
        @JsonProperty("token_type") String tokenType,
        @JsonProperty("expires_at") Instant expiresAt,
        @JsonProperty("jti") String jti,
        @JsonProperty("pat_id") UUID patId,
        @JsonProperty("scope") String scope) {

    /**
     * Hides the token from any log line that prints the object.
     *
     * @return a text without the token
     */
    @Override
    public String toString() {
        return "AgentTokenExchangeResponse[patId=" + patId + ", accessToken=REDACTED]";
    }
}
