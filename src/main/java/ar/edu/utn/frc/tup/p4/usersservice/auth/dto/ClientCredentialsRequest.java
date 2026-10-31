package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import java.util.UUID;

public record ClientCredentialsRequest(
        @NotBlank @JsonProperty("client_id") String clientId,
        @NotBlank @JsonProperty("client_secret") String clientSecret,
        @NotBlank @JsonProperty("grant_type") String grantType,
        @NotBlank String scope,
        String audience,
        @JsonProperty("on_behalf_of") String onBehalfOf,
        @JsonProperty("organization_id") UUID organizationId) {

    /**
     * Creates a request without an organization assertion.
     *
     * @param clientIdValue the service client identifier
     * @param clientSecretValue the client secret
     * @param grantTypeValue the OAuth grant type
     * @param scopeValue the requested scope
     * @param audienceValue the token audience
     * @param onBehalfOfValue the delegated account, or {@code null}
     */
    @SuppressWarnings("PMD.CommentSize") // Each constructor parameter needs its contract.
    public ClientCredentialsRequest(String clientIdValue, String clientSecretValue, String grantTypeValue,
                                    String scopeValue, String audienceValue, String onBehalfOfValue) {
        this(clientIdValue, clientSecretValue, grantTypeValue, scopeValue, audienceValue, onBehalfOfValue, null);
    }
}
