package ar.edu.utn.frc.tup.p4.usersservice.auth.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AssessmentTokenRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.AssessmentTokenResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AssessmentTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Private endpoint for a granted service client to request assessment tokens. */
@Tag(name = "Assessment tokens", description = "Issues student assessment bearer tokens to authorized services.")
@SecurityRequirement(name = OpenApiConfig.SERVICE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}/auth")
public class AssessmentTokenController {

    /** Authority required to invoke assessment-token issuance. */
    private static final String ISSUANCE_SCOPE = "users.assessment.issue";
    /** Media type used for documented error responses. */
    private static final String PROBLEM_MEDIA_TYPE = "application/problem+json";
    /** Shared OpenAPI schema reference for problem responses. */
    private static final String PROBLEM_SCHEMA_REF = "#/components/schemas/ProblemDetail";
    /** Assessment-token validation and signing service. */
    private final AssessmentTokenService assessments;

    /**
     * Creates the private assessment-token endpoint.
     *
     * @param assessmentTokenService validates and signs assessment tokens
     */
    public AssessmentTokenController(AssessmentTokenService assessmentTokenService) {
        this.assessments = assessmentTokenService;
    }

    /**
     * Issues an assessment token after checking gateway identity and service scope.
     *
     * @param authentication identity and scopes established by the gateway
     * @param request requested student, attempt, audience, scopes and expiry
     * @return the bearer token and its exact expiry metadata
     */
    @Operation(summary = "Issues a student assessment token",
            description = "Requires an authenticated service principal with users.assessment.issue and an explicit assessment token grant.")
    @ApiResponse(responseCode = "200", description = "Assessment bearer token issued.")
    @ApiResponse(responseCode = "400", description = "application/problem+json with type validation.",
            content = @Content(mediaType = PROBLEM_MEDIA_TYPE,
                    schema = @Schema(ref = PROBLEM_SCHEMA_REF)))
    @ApiResponse(responseCode = "403", description = "application/problem+json with type access-denied.",
            content = @Content(mediaType = PROBLEM_MEDIA_TYPE,
                    schema = @Schema(ref = PROBLEM_SCHEMA_REF)))
    @ApiResponse(responseCode = "503", description = "application/problem+json with type storage-unavailable.",
            content = @Content(mediaType = PROBLEM_MEDIA_TYPE,
                    schema = @Schema(ref = PROBLEM_SCHEMA_REF)))
    @PostMapping("/assessment-tokens")
    @SkipAccountGate({SkipAccountGate.Gate.ACCOUNT_STATUS, SkipAccountGate.Gate.PASSWORD,
            SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    public AssessmentTokenResponse issue(Authentication authentication,
                                        @Valid @RequestBody AssessmentTokenRequest request) {
        GatewayPrincipal principal = requireIssuer(authentication);
        Set<String> scopes = request.scopes().stream().collect(Collectors.toSet());
        var issued = assessments.issue(principal.serviceId(), request.studentId(), request.attemptId(),
                request.expiresAt(), request.audience(), scopes);
        return new AssessmentTokenResponse(issued.accessToken(), "Bearer", issued.expiresAt(), issued.jti());
    }

    /**
     * Deletes an attempt's Redis liveness marker. Repeating the request is safe.
     *
     * @param authentication identity and scopes established by the gateway
     * @param attemptId attempt identifier in the assessment token's {@code aid}
     * @return no content after the marker is absent
     */
    @Operation(summary = "Revokes assessment tokens for an attempt",
            description = "Requires the same service identity and grants as issuance. The request is idempotent.")
    @ApiResponse(responseCode = "204", description = "Attempt marker deleted or already absent.")
    @ApiResponse(responseCode = "400", description = "application/problem+json with type validation.",
            content = @Content(mediaType = PROBLEM_MEDIA_TYPE,
                    schema = @Schema(ref = PROBLEM_SCHEMA_REF)))
    @ApiResponse(responseCode = "403",
            description = "application/problem+json with type access-denied or organization-required.",
            content = @Content(mediaType = PROBLEM_MEDIA_TYPE,
                    schema = @Schema(ref = PROBLEM_SCHEMA_REF)))
    @ApiResponse(responseCode = "503", description = "application/problem+json with type storage-unavailable.",
            content = @Content(mediaType = PROBLEM_MEDIA_TYPE,
                    schema = @Schema(ref = PROBLEM_SCHEMA_REF)))
    @DeleteMapping("/assessment-tokens/{attempt_id}")
    @SkipAccountGate({SkipAccountGate.Gate.ACCOUNT_STATUS, SkipAccountGate.Gate.PASSWORD,
            SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    public ResponseEntity<Void> revoke(Authentication authentication,
                                        @PathVariable("attempt_id") UUID attemptId) {
        GatewayPrincipal principal = requireIssuer(authentication);
        assessments.revoke(principal.serviceId(), attemptId, principal.organizationId());
        return ResponseEntity.noContent().build();
    }

    private GatewayPrincipal requireIssuer(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof GatewayPrincipal principal)
                || !principal.isService()
                || authentication.getAuthorities().stream()
                    .noneMatch(authority -> ISSUANCE_SCOPE.equals(authority.getAuthority()))) {
            throw ApiException.accessDenied();
        }
        return principal;
    }
}
