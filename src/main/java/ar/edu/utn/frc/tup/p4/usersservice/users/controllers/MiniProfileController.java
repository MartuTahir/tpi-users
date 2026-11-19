package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.ByIdsRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.MiniProfileByIdResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.MiniProfileResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.MiniProfileService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationResourceGuard;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** The profile card of another account, open to every signed-in person. */
@Tag(name = "Mini profile", description = "The profile card of another account.")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}")
@SuppressWarnings("PMD.CommentSize")
public class MiniProfileController {

    /** Builds the card. */
    private final MiniProfileService miniProfiles;

    /** Checks target row ownership against gateway organization context. */
    private final OrganizationResourceGuard organizationGuard;

    /**
     * @param miniProfileService builds the card
     * @param resourceOrganizationGuard validates target ownership
     */
    public MiniProfileController(MiniProfileService miniProfileService,
                                 OrganizationResourceGuard resourceOrganizationGuard) {
        this.miniProfiles = miniProfileService;
        this.organizationGuard = resourceOrganizationGuard;
    }

    /**
     * Returns the card of an active account.
     *
     * @param id the account whose card is requested
     * @param principal trusted gateway caller
     * @return the card, profile details included
     */
    @Operation(summary = "Another person's profile card",
            description = """
                    `{id}` is the account id or its `public_ref`, the opaque reference that a public
                    URL uses so that it does not carry the id.
                    What a signed-in person may see of someone else: name, GitHub username,
                    avatar, banner, the short description and the optional profile data the user
                    filled in (`country`, `city`, `time_zone`, `workplace` and up to four
                    `social_links`). Any role may call it, STUDENT included - that is what
                    separates it from `GET /profile/{id}`, which stays closed to a STUDENT. It
                    never returns e-mail (nor its course-visibility flag), legajo, account status
                    or access dates, whoever asks. `avatar_url` and `banner_url` are presigned and
                    valid for one hour: do not keep them past that. A service token needs the
                    `users.profile.read` scope.""")
    @ApiResponse(responseCode = "200", description = "The card; absent fields are `null`.")
    @ApiResponse(responseCode = "403", description = "`type`: `access-denied`. A service token "
            + "without the `users.profile.read` scope.")
    @ApiResponse(responseCode = "404", description = "`type`: `route-not-found`. The account does "
            + "not exist, is deactivated or is not active yet; the three answer alike.")
    // Same gate as GET /profile/{id}: a person, or a service with the scope.
    @PreAuthorize("principal.isPerson() or hasAuthority('users.profile.read')")
    @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "users.profile-card.read",
            legacyRoles = {"ADMIN", "GESTOR", "PROFESSOR", "STUDENT"}, serviceScopes = {"users.profile.read"})
    @GetMapping("/profile/{id}/mini")
    public MiniProfileResponse miniProfile(@AuthenticationPrincipal GatewayPrincipal principal,
                                           @PathVariable String id) {
        UUID target = miniProfiles.resolveId(id);
        UUID organizationId = organizationGuard.requireReadableTarget(principal, target);
        return miniProfiles.find(target, organizationId);
    }

    /**
     * Returns mini profiles for up to 200 accounts of the caller's organization in one request.
     *
     * @param principal trusted gateway caller
     * @param request ids to resolve
     * @return one row per distinct id, in request order
     */
    @Operation(summary = "Batch mini profiles (service scope `users.profile.mini.read`)",
            description = """
                    `user_ids` must contain 1..200 UUIDs. The response has one row per distinct id,
                    ordered by first appearance. Only ACTIVE, non-deleted accounts are found;
                    missing, deleted and inactive accounts all return `{"id": ..., "found": false}`.
                    Found rows contain only id, found, names, GitHub username and a one-hour avatar URL.
                    A person may call this endpoint, or a service token must have the dedicated
                    `users.profile.mini.read` scope; that scope does not grant the full profile.
                    Only accounts of the caller's organization are found; an account of another
                    organization answers `found: false`, like a missing one. A person reads in the
                    organization the gateway injects (a platform account in the platform namespace,
                    or in an organization through a current support session). A service names its
                    organization with the `organization_id` query parameter (P9), which is required:
                    a call without it is `403 access-denied`.
                    """)
    @ApiResponse(responseCode = "200", description = "One mini-profile row per distinct id.")
    @ApiResponse(responseCode = "400", description = "Invalid request body or UUID list. `type`: `validation`.")
    @ApiResponse(responseCode = "401", description = "No validated gateway identity. `type`: `not-authenticated`.")
    @ApiResponse(responseCode = "403", description = "Caller lacks the scope. `type`: `access-denied`.")
    @SecurityRequirements({
        @SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME),
        @SecurityRequirement(name = OpenApiConfig.SERVICE_SCHEME)
    })
    @PreAuthorize("principal.isPerson() or hasAuthority('users.profile.mini.read')")
    @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "users.profile-card.read",
            legacyRoles = {"ADMIN", "GESTOR", "PROFESSOR", "STUDENT"},
            serviceScopes = {"users.profile.mini.read"})
    @PostMapping("/profile/mini/by-ids")
    public List<MiniProfileByIdResponse> miniProfilesByIds(@AuthenticationPrincipal GatewayPrincipal principal,
                                                           @Valid @RequestBody ByIdsRequest request) {
        UUID organizationId = organizationGuard.requireReadableScope(principal);
        return miniProfiles.findAll(request.userIds(), organizationId);
    }
}
