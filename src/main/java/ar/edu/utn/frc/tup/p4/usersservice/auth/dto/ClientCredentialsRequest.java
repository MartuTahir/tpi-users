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

    public ClientCredentialsRequest(String clientId, String clientSecret, String grantType,
                                    String scope, String audience, String onBehalfOf) {
        this(clientId, clientSecret, grantType, scope, audience, onBehalfOf, null);
    }
}
