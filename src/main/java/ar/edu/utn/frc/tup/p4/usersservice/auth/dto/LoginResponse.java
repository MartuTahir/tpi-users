package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

/**
 * Phase-one login response containing no authentication tokens.
 *
 * @param challengeId identifier of the second-factor challenge
 * @param message user-facing challenge instructions
 */
public record LoginResponse(String challengeId, String message) { }
