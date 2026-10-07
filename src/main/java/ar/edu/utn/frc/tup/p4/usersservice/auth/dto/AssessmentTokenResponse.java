package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * Issued assessment bearer token and its exact expiration metadata.
 *
 * @param accessToken the compact signed token
 * @param tokenType the bearer token type
 * @param expiresAt the exact signed expiration
 * @param jti the unique token identifier
 */
public record AssessmentTokenResponse(@JsonProperty("access_token") String accessToken,
                                      @JsonProperty("token_type") String tokenType,
                                      @JsonProperty("expires_at") Instant expiresAt,
                                      @JsonProperty("jti") String jti) {
}
