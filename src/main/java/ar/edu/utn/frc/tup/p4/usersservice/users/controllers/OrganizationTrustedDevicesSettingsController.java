package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.TrustedDevicesSetting;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationTrustedDevicesSettingResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationTrustedDevicesSettingsService;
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

/** Organization and platform settings for the maximum of trusted devices. */
@RestController
@RequestMapping("${app.api.private-path}")
public class OrganizationTrustedDevicesSettingsController {

    /** Only a signed-in person may call these endpoints. */
    private static final String PERSON_ONLY = "principal.isPerson()";

    /** Legacy role that keeps access during the permission transition. */
    private static final String ADMIN_ROLE = "ADMIN";

    /** Settings service used by every endpoint of this controller. */
    private final OrganizationTrustedDevicesSettingsService settings;

    /**
     * Creates the controller.
     *
     * @param settingsService the trusted-devices settings service
     */
    public OrganizationTrustedDevicesSettingsController(OrganizationTrustedDevicesSettingsService settingsService) {
        this.settings = settingsService;
    }

    /**
     * Reads the maximum of trusted devices of the caller's organization.
     *
     * @param principal the signed-in person
     * @return the organization and the limit in force
     */
    @GetMapping("/me/organization/settings/trusted-devices")
    @PreAuthorize(PERSON_ONLY)
    @RequirePermission(value = "users.organization.read", legacyRoles = {ADMIN_ROLE})
    public OrganizationTrustedDevicesSettingResponse mine(@AuthenticationPrincipal GatewayPrincipal principal) {
        return settings.mine(requirePerson(principal));
    }

    /**
     * Changes the maximum of trusted devices of the caller's organization.
     *
     * @param principal the signed-in person
     * @param request the new limit
     * @return the organization and the limit in force
     */
    @PutMapping("/me/organization/settings/trusted-devices")
    @PreAuthorize(PERSON_ONLY)
    @RequirePermission(value = "users.organization.write", legacyRoles = {ADMIN_ROLE})
    public OrganizationTrustedDevicesSettingResponse updateMine(@AuthenticationPrincipal GatewayPrincipal principal,
            @Valid @RequestBody TrustedDevicesSetting request) {
        return settings.updateMine(requirePerson(principal), request);
    }

    /**
     * Reads the maximum of trusted devices of any organization, as an operator.
     *
     * @param principal the signed-in person
     * @param id the target organization
     * @return the organization and the limit in force
     */
    @GetMapping("/platform/organizations/{id}/settings/trusted-devices")
    @PreAuthorize(PERSON_ONLY)
    @RequirePermission(value = "platform.organization.read", legacyRoles = {ADMIN_ROLE})
    public OrganizationTrustedDevicesSettingResponse platform(@AuthenticationPrincipal GatewayPrincipal principal,
                                                       @PathVariable UUID id) {
        return settings.platform(requirePerson(principal), id);
    }

    /**
     * Changes the maximum of trusted devices of any organization, as an operator.
     *
     * @param principal the signed-in person
     * @param id the target organization
     * @param request the new limit
     * @return the organization and the limit in force
     */
    @PutMapping("/platform/organizations/{id}/settings/trusted-devices")
    @PreAuthorize(PERSON_ONLY)
    @RequirePermission(value = "platform.organization.write", legacyRoles = {ADMIN_ROLE})
    public OrganizationTrustedDevicesSettingResponse updatePlatform(@AuthenticationPrincipal GatewayPrincipal principal,
            @PathVariable UUID id,
            @Valid @RequestBody TrustedDevicesSetting request) {
        return settings.updatePlatform(requirePerson(principal), id, request);
    }

    private static UUID requirePerson(GatewayPrincipal principal) {
        if (principal == null || !principal.isPerson()) {
            throw ApiException.accessDenied();
        }
        return principal.id();
    }
}
