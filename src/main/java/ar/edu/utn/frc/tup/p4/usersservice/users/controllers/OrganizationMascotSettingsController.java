package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.MascotSetting;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationMascotSettingResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationMascotSettingsService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.UUID;

/** Organization setting for the mascot. */
@RestController
@RequestMapping("${app.api.private-path}")
public class OrganizationMascotSettingsController {

    /** Only a signed-in person may call these endpoints. */
    private static final String PERSON_ONLY = "principal.isPerson()";

    /** Legacy role that keeps access during the permission transition. */
    private static final String ADMIN_ROLE = "ADMIN";

    /** Settings service used by every endpoint of this controller. */
    private final OrganizationMascotSettingsService settings;

    /**
     * Creates the controller.
     *
     * @param settingsService the mascot settings service
     */
    public OrganizationMascotSettingsController(OrganizationMascotSettingsService settingsService) {
        this.settings = settingsService;
    }

    /**
     * Reads the mascot setting of the caller's organization.
     *
     * @param principal the signed-in person
     * @return the organization and its current setting
     */
    @GetMapping("/me/organization/settings/mascot")
    @PreAuthorize(PERSON_ONLY)
    @RequirePermission(value = "users.organization.read", legacyRoles = {ADMIN_ROLE})
    public OrganizationMascotSettingResponse mine(@AuthenticationPrincipal GatewayPrincipal principal) {
        return settings.mine(requirePerson(principal));
    }

    /**
     * Changes the mascot setting of the caller's organization.
     *
     * @param principal the signed-in person
     * @param request the new setting
     * @return the organization and its updated setting
     */
    @PutMapping("/me/organization/settings/mascot")
    @PreAuthorize(PERSON_ONLY)
    @RequirePermission(value = "users.organization.write", legacyRoles = {ADMIN_ROLE})
    public OrganizationMascotSettingResponse updateMine(@AuthenticationPrincipal GatewayPrincipal principal,
            @Valid @RequestBody MascotSetting request) {
        return settings.updateMine(requirePerson(principal), request);
    }

    private static UUID requirePerson(GatewayPrincipal principal) {
        if (principal == null || !principal.isPerson()) {
            throw ApiException.accessDenied();
        }
        return principal.id();
    }
}
