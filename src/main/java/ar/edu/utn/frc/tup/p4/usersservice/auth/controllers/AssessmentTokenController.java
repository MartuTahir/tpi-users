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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;
import java.util.stream.Collectors;

/** Private endpoint for a granted service client to request assessment tokens. */
@Tag(name = "Assessment tokens", description = "Issues student assessment bearer tokens to authorized services.")
@SecurityRequirement(name = OpenApiConfig.SERVICE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}/auth")
public class AssessmentTokenController {

    /** Authority required to invoke assessment-token issuance. */
    private static final String ISSUANCE_SCOPE = "users.assessment.issue";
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
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(ref = "#/components/schemas/ProblemDetail")))
    @ApiResponse(responseCode = "403", description = "application/problem+json with type access-denied.",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(ref = "#/components/schemas/ProblemDetail")))
    @PostMapping("/assessment-tokens")
    @SkipAccountGate({SkipAccountGate.Gate.ACCOUNT_STATUS, SkipAccountGate.Gate.PASSWORD,
            SkipAccountGate.Gate.ONBOARDING})
    public AssessmentTokenResponse issue(Authentication authentication,
                                        @Valid @RequestBody AssessmentTokenRequest request) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof GatewayPrincipal principal)
                || !principal.isService()
                || authentication.getAuthorities().stream()
                    .noneMatch(authority -> ISSUANCE_SCOPE.equals(authority.getAuthority()))) {
            throw ApiException.accessDenied();
        }
        Set<String> scopes = request.scopes().stream().collect(Collectors.toSet());
        var issued = assessments.issue(principal.serviceId(), request.studentId(), request.attemptId(),
                request.expiresAt(), request.audience(), scopes);
        return new AssessmentTokenResponse(issued.accessToken(), "Bearer", issued.expiresAt(), issued.jti());
    }
}
