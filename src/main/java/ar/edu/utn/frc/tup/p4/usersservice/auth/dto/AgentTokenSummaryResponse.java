package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.AgentPersonalAccessToken;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A token as listed: enough to recognise and revoke it, never the secret or its hash.
 *
 * @param id token id
 * @param clientId agent client
 * @param label the owner's label
 * @param scopes granted scopes, sorted
 * @param tokenHint last four characters of the secret
 * @param createdAt creation instant
 * @param lastUsedAt last exchange, or null
 * @param expiresAt expiry instant
 * @param revokedAt revocation instant, or null
 * @param status ACTIVE, EXPIRED or REVOKED
 */
@SuppressWarnings("PMD.CommentSize")
public record AgentTokenSummaryResponse(
        @JsonProperty("id") UUID id,
        @JsonProperty("client_id") String clientId,
        @JsonProperty("label") String label,
        @JsonProperty("scopes") List<String> scopes,
        @JsonProperty("token_hint") String tokenHint,
        @JsonProperty("created_at") Instant createdAt,
        @JsonProperty("last_used_at") Instant lastUsedAt,
        @JsonProperty("expires_at") Instant expiresAt,
        @JsonProperty("revoked_at") Instant revokedAt,
        @JsonProperty("status") AgentPersonalAccessToken.Status status) {

    /**
     * Maps a stored token.
     *
     * @param token the stored token
     * @param now the instant the status is judged at
     * @return the listing row
     */
    public static AgentTokenSummaryResponse of(AgentPersonalAccessToken token, Instant now) {
        return new AgentTokenSummaryResponse(token.getId(), token.getClientId(), token.getLabel(),
                List.copyOf(token.getScopes()), token.getTokenHint(), token.getCreatedAt(),
                token.getLastUsedAt(), token.getExpiresAt(), token.getRevokedAt(), token.statusAt(now));
    }
}
