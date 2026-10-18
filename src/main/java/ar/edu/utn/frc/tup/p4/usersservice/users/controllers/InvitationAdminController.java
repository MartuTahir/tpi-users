package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationRevocationService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationResourceGuard;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Locale;
import java.util.UUID;

/**
 * Administrative operation of the invitation flow: revoke live links after an
 * incident (a leaked roster, a wrong address, a token mailed by mistake).
 */
@Tag(name = "Invitations (admin)",
     description = "Revokes live invitation links. ADMIN only.")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}/invitations")
public class InvitationAdminController {

    /** Applies and audits the revocation. */
    private final InvitationRevocationService revocations;

    /** Checks the administrator's trusted organization context. */
    private final OrganizationResourceGuard organizationGuard;

    /**
     * @param invitationRevocationService revocation orchestration
     * @param resourceOrganizationGuard checks the administrator's organization
     */
    public InvitationAdminController(InvitationRevocationService invitationRevocationService,
                                     OrganizationResourceGuard resourceOrganizationGuard) {
        this.revocations = invitationRevocationService;
        this.organizationGuard = resourceOrganizationGuard;
    }

    /**
     * Revokes the live links of a cohort, or of one (cohort, e-mail) pair.
     * Idempotent: revoking what is already gone still answers 204.
     *
     * @param courseCohortId cohort whose links are revoked
     * @param email the address to revoke, omitted for the whole cohort
     * @param principal the authenticated administrator, for the audit trail
     */
    @Operation(summary = "Revokes invitation links (ADMIN)",
               description = """
                       Without `email`, every live link of the cohort is deleted; with it,
                       only that pair. Idempotent: it always answers 204. Each call publishes
                       an `INVITATION_TOKEN_REVOKED` audit event before touching Redis.""")
    @ApiResponse(responseCode = "204", description = "Revoked (or there was nothing to revoke).")
    @ApiResponse(responseCode = "403", description = "`type`: `access-denied`. The caller is not ADMIN.")
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@usersAuthorization.allowed(authentication, 'users.invitations.write', 'ADMIN')")
    public void revoke(@RequestParam("course_cohort_id") UUID courseCohortId,
                       @RequestParam(name = "email", required = false) String email,
                       @AuthenticationPrincipal GatewayPrincipal principal) {
        UUID organizationId = organizationGuard.requireWritableOrganizationActor(principal);
        revocations.revoke(courseCohortId,
                email == null ? null : email.trim().toLowerCase(Locale.ROOT),
                principal.id(), organizationId);
    }
}
