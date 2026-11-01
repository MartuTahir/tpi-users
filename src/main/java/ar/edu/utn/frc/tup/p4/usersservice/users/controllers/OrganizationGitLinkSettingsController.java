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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.UUID;

/** Organization and platform settings for the Git provider onboarding rule. */
@RestController
@RequestMapping("${app.api.private-path}")
public class OrganizationGitLinkSettingsController {

    /** Only a signed-in person may call these endpoints. */
    private static final String PERSON_ONLY = "principal.isPerson()";

    /** Legacy role that keeps access during the permission transition. */
    private static final String ADMIN_ROLE = "ADMIN";

    /** Settings service used by every endpoint of this controller. */
    private final OrganizationGitLinkSettingsService settings;

    /**
     * Creates the controller.
     *
     * @param settingsService the Git-link settings service
     */
    public OrganizationGitLinkSettingsController(OrganizationGitLinkSettingsService settingsService) {
        this.settings = settingsService;
    }

    /**
     * Reads the Git-link requirement of the caller's organization.
     *
     * @param principal the signed-in person
     * @return the organization and its current requirement
     */
    @GetMapping("/me/organization/settings/git-link")
    @PreAuthorize(PERSON_ONLY)
    @RequirePermission(value = "users.organization.read", legacyRoles = {ADMIN_ROLE})
    public OrganizationGitLinkSettingResponse mine(@AuthenticationPrincipal GatewayPrincipal principal) {
        return settings.mine(requirePerson(principal));
    }

    /**
     * Changes the Git-link requirement of the caller's organization.
     *
     * @param principal the signed-in person
     * @param request the new requirement
     * @return the organization and its updated requirement
     */
    @PutMapping("/me/organization/settings/git-link")
    @PreAuthorize(PERSON_ONLY)
    @RequirePermission(value = "users.organization.write", legacyRoles = {ADMIN_ROLE})
    public OrganizationGitLinkSettingResponse updateMine(@AuthenticationPrincipal GatewayPrincipal principal,
            @Valid @RequestBody GitLinkSetting request) {
        return settings.updateMine(requirePerson(principal), request);
    }

    /**
     * Reads the Git-link requirement of any organization, as a platform operator.
     *
     * @param principal the signed-in person
     * @param id the target organization
     * @return the organization and its current requirement
     */
    @GetMapping("/platform/organizations/{id}/settings/git-link")
    @PreAuthorize(PERSON_ONLY)
    @RequirePermission(value = "platform.organization.read", legacyRoles = {ADMIN_ROLE})
    public OrganizationGitLinkSettingResponse platform(@AuthenticationPrincipal GatewayPrincipal principal,
                                                       @PathVariable UUID id) {
        return settings.platform(requirePerson(principal), id);
    }

    /**
     * Changes the Git-link requirement of any organization, as a platform operator.
     *
     * @param principal the signed-in person
     * @param id the target organization
     * @param request the new requirement
     * @return the organization and its updated requirement
     */
    @PutMapping("/platform/organizations/{id}/settings/git-link")
    @PreAuthorize(PERSON_ONLY)
    @RequirePermission(value = "platform.organization.write", legacyRoles = {ADMIN_ROLE})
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
