package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Request data for issuing a short-lived assessment token.
 *
 * @param studentId the student subject
 * @param attemptId the attempt identifier
 * @param expiresAt the requested expiration
 * @param audience the target service
 * @param scopes the requested assessment scopes
 */
@SuppressWarnings("PMD.CommentSize")
public record AssessmentTokenRequest(
        @NotNull UUID studentId,
        @NotNull UUID attemptId,
        @NotNull Instant expiresAt,
        @NotBlank String audience,
        @NotEmpty List<@NotBlank String> scopes) {
}
