package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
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
        @NotNull @JsonProperty("student_id") UUID studentId,
        @NotNull @JsonProperty("attempt_id") UUID attemptId,
        @NotNull @JsonProperty("expires_at") Instant expiresAt,
        @NotBlank @JsonProperty("audience") String audience,
        @NotEmpty @JsonProperty("scopes") List<@NotBlank String> scopes) {
}
