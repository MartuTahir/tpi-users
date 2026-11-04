package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationServiceLookupResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationServiceLookupService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Service-to-service organization lookup, used by Backoffice to title its reports. */
@Tag(name = "Organizations",
     description = "Organization identity and settings.")
@SecurityRequirement(name = OpenApiConfig.SERVICE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}")
@SuppressWarnings("PMD.CommentSize")
public class OrganizationServiceController {

    /** Success response code. */
    private static final String OK = "200";

    /** No validated gateway identity. */
    private static final String UNAUTHORIZED = "401";

    /** Missing required scope. */
    private static final String FORBIDDEN = "403";

    /** Description for {@link #UNAUTHORIZED}. */
    private static final String NOT_AUTHENTICATED_DESC =
            "No validated gateway identity. `type`: `not-authenticated`.";

    /** Description for {@link #FORBIDDEN}. */
    private static final String ACCESS_DENIED_DESC = "Caller lacks the scope. `type`: `access-denied`.";

    /** Lookup service. */
    private final OrganizationServiceLookupService lookupService;

    /**
     * @param organizationServiceLookupService lookup service
     */
    public OrganizationServiceController(OrganizationServiceLookupService organizationServiceLookupService) {
        this.lookupService = organizationServiceLookupService;
    }

    /**
     * Identity of one organization.
     *
     * @param principal validated gateway identity and organization context
     * @param organizationId the organization id
     * @return id, slug, name, display name and status
     */
    @Operation(summary = "Organization lookup (service scope `users.organizations.read`)",
               description = """
                        Returns `id`, `slug`, `name`, `display_name` and `status` of the organization,
                        in any status (`ACTIVE` or `SUSPENDED`; the caller decides what is usable).
                        Nothing else is returned: no branding, invitations or personal data.
                        `404 route-not-found` when the id does not exist or differs from the
                        service's `organization_id` (P9), so another organization cannot be read or
                        probed. Missing scope is `403 access-denied`, not 401; no identity is 401.""")
    @ApiResponse(responseCode = OK, description = "The organization's identity.")
    @ApiResponse(responseCode = UNAUTHORIZED, description = NOT_AUTHENTICATED_DESC)
    @ApiResponse(responseCode = FORBIDDEN, description = ACCESS_DENIED_DESC)
    @ApiResponse(responseCode = "404",
            description = "Unknown organization, or not the validated one. `type`: `route-not-found`.")
    @PreAuthorize("hasAuthority('users.organizations.read')")
    @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "users.organizations.read",
            serviceScopes = {"users.organizations.read"})
    @GetMapping("/organizations/{organizationId}")
    public OrganizationServiceLookupResponse lookup(@AuthenticationPrincipal GatewayPrincipal principal,
                                                    @PathVariable UUID organizationId) {
        return lookupService.lookup(organizationId, principal.organizationId());
    }
}
