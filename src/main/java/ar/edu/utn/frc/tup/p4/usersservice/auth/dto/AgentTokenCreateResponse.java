package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The created token. The secret appears here and nowhere else, once.
 *
 * @param id token id
 * @param token the secret, shown once
 * @param clientId agent client
 * @param label the owner's label
 * @param scopes granted scopes, sorted
 * @param createdAt creation instant
 * @param expiresAt expiry instant
 */
@SuppressWarnings("PMD.CommentSize")
public record AgentTokenCreateResponse(
        @JsonProperty("id") UUID id,
        @JsonProperty("token") String token,
        @JsonProperty("client_id") String clientId,
        @JsonProperty("label") String label,
        @JsonProperty("scopes") List<String> scopes,
        @JsonProperty("created_at") Instant createdAt,
        @JsonProperty("expires_at") Instant expiresAt) {

    /**
     * Hides the secret from any log line that prints the object.
     *
     * @return a text without the secret
     */
    @Override
    public String toString() {
        return "AgentTokenCreateResponse[id=" + id + ", token=REDACTED]";
    }
}
