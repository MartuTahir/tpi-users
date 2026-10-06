package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import java.time.Instant;

/**
 * Issued assessment bearer token and its exact expiration metadata.
 *
 * @param accessToken the compact signed token
 * @param tokenType the bearer token type
 * @param expiresAt the exact signed expiration
 * @param jti the unique token identifier
 */
public record AssessmentTokenResponse(String accessToken, String tokenType,
                                      Instant expiresAt, String jti) {
}
