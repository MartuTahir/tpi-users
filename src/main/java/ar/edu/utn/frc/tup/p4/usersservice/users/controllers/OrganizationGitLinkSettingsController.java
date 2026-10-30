package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GitLinkSetting;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationGitLinkSettingResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationGitLinkSettingsService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

/** Organization and platform settings for the Git provider onboarding rule. */
@RestController
@RequestMapping("${app.api.private-path}")
public class OrganizationGitLinkSettingsController {
    private final OrganizationGitLinkSettingsService settings;

    public OrganizationGitLinkSettingsController(OrganizationGitLinkSettingsService settings) {
        this.settings = settings;
    }

    @GetMapping("/me/organization/settings/git-link")
    @PreAuthorize("principal.isPerson()")
    @RequirePermission(value = "users.organization.read", legacyRoles = {"ADMIN"})
    public OrganizationGitLinkSettingResponse mine(@AuthenticationPrincipal GatewayPrincipal principal) {
        return settings.mine(requirePerson(principal));
    }

    @PutMapping("/me/organization/settings/git-link")
    @PreAuthorize("principal.isPerson()")
    @RequirePermission(value = "users.organization.write", legacyRoles = {"ADMIN"})
    public OrganizationGitLinkSettingResponse updateMine(@AuthenticationPrincipal GatewayPrincipal principal,
            @Valid @RequestBody GitLinkSetting request) {
        return settings.updateMine(requirePerson(principal), request);
    }

    @GetMapping("/platform/organizations/{id}/settings/git-link")
    @PreAuthorize("principal.isPerson()")
    @RequirePermission(value = "platform.organization.read", legacyRoles = {"ADMIN"})
    public OrganizationGitLinkSettingResponse platform(@AuthenticationPrincipal GatewayPrincipal principal,
                                                       @PathVariable UUID id) {
        return settings.platform(requirePerson(principal), id);
    }

    @PutMapping("/platform/organizations/{id}/settings/git-link")
    @PreAuthorize("principal.isPerson()")
    @RequirePermission(value = "platform.organization.write", legacyRoles = {"ADMIN"})
    public OrganizationGitLinkSettingResponse updatePlatform(@AuthenticationPrincipal GatewayPrincipal principal,
            @PathVariable UUID id,
            @Valid @RequestBody GitLinkSetting request) {
        return settings.updatePlatform(requirePerson(principal), id, request);
    }

    private static UUID requirePerson(GatewayPrincipal principal) {
        if (principal == null || !principal.isPerson()) {
            throw ApiException.accessDenied();
        }
        return principal.id();
    }
}
