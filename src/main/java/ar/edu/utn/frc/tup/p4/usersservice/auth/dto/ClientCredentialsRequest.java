package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

public record ClientCredentialsRequest(
        @NotBlank @JsonProperty("client_id") String clientId,
        @NotBlank @JsonProperty("client_secret") String clientSecret,
        @NotBlank @JsonProperty("grant_type") String grantType,
        @NotBlank String scope,
        String audience,
        @JsonProperty("on_behalf_of") String onBehalfOf) {
}
