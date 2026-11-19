package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.EffectivePermissionsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationResourceGuard;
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

/**
 * What an account may do: the internal endpoint other services ask, and the
 * capabilities of the caller for the frontend. Both are the same calculation.
 */
// Javadoc kept whole: each @param needs its own line.
@SuppressWarnings("PMD.CommentSize")
@Tag(name = "Permissions", description = "Effective permissions of an account.")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}")
public class PermissionsController {

    /** The one calculation. */
    private final EffectivePermissionService permissions;

    /** Checks user subject ownership for internal permission lookups. */
    private final OrganizationResourceGuard organizationGuard;

    /** Resolves the public slug for the current organization scope. */
    private final OrganizationRepository organizations;

    /**
     * @param effectivePermissionService the one calculation
     * @param resourceOrganizationGuard checks subject ownership
     * @param organizationRepository resolves organization slugs
     */
    public PermissionsController(EffectivePermissionService effectivePermissionService,
                                 OrganizationResourceGuard resourceOrganizationGuard,
                                 OrganizationRepository organizationRepository) {
        this.permissions = effectivePermissionService;
        this.organizationGuard = resourceOrganizationGuard;
        this.organizations = organizationRepository;
    }

    /**
     * Effective permissions of an account, for a service that enforces them.
     *
     * @param id the account
     * @param principal trusted gateway service caller
     * @return its organization, version and permissions, empty for an account that cannot act
     */
    @Operation(summary = "Effective permissions of an account (services only)",
            description = "A service asks this with its own token. A blocked, deactivated or suspended account "
                    + "answers an empty list. Never answers a person, a session or an assessment token.")
    @ApiResponse(responseCode = "200", description = "The effective permissions.")
    @ApiResponse(responseCode = "403", description = "`type`: `access-denied`. Requires role MS and `users.authz.read`.")
    @ApiResponse(responseCode = "404", description = "`type`: `route-not-found`. The account does not exist.")
    @GetMapping("/internal/authz/users/{id}/permissions")
    @PreAuthorize("hasRole('MS') and hasAuthority('users.authz.read')")
    @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "users.authz.read", serviceScopes = {"users.authz.read"})
    public EffectivePermissionsResponse ofAccount(@AuthenticationPrincipal GatewayPrincipal principal,
                                                  @PathVariable UUID id) {
        organizationGuard.requirePermissionTarget(principal, id);
        return permissions.snapshot(id).map(this::response)
                .orElseThrow(ApiException::routeNotFound);
    }

    /**
     * The capabilities of the caller. Informative: the backend validates every request itself.
     *
     * @param principal the signed-in person
     * @return the caller's organization, version and permissions
     */
    @Operation(summary = "Own capabilities",
            description = "What the signed-in person may do, for the frontend. Never a source of authorization.")
    @ApiResponse(responseCode = "200", description = "The effective permissions of the caller.")
    @GetMapping("/me/capabilities")
    @PreAuthorize("principal.isPerson()")
    public EffectivePermissionsResponse mine(@AuthenticationPrincipal GatewayPrincipal principal) {
        return permissions.snapshot(principal.id()).map(this::response)
                .orElseThrow(ApiException::accessDenied);
    }

    // PMD 7.7 does not see the method-reference usage (this::x / X::x).
    @SuppressWarnings("PMD.UnusedPrivateMethod")
    private EffectivePermissionsResponse response(EffectivePermissionService.Snapshot snapshot) {
        String organizationSlug = snapshot.organizationId() == null ? null
                : organizations.findById(snapshot.organizationId()).map(organization -> organization.getSlug())
                .orElse(null);
        return new EffectivePermissionsResponse(snapshot.userId().toString(),
                snapshot.organizationId() == null ? null : snapshot.organizationId().toString(), organizationSlug,
                snapshot.version(), snapshot.permissions().stream().sorted().toList());
    }
}
