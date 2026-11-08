package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.MascotSetting;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationMascotSettingResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

/** Reads and changes the mascot of an organization. */
@Service
public class OrganizationMascotSettingsService {

    /** Snapshot of what the actor may do in its organization. */
    private final EffectivePermissionService permissions;

    /** Organization rows that carry the setting. */
    private final OrganizationRepository organizations;

    /**
     * Creates the service.
     *
     * @param permissionService snapshot of what the actor may do
     * @param organizationRepository organization rows that carry the setting
     */
    public OrganizationMascotSettingsService(EffectivePermissionService permissionService,
                                              OrganizationRepository organizationRepository) {
        this.permissions = permissionService;
        this.organizations = organizationRepository;
    }

    /**
     * Reads the mascot setting of the actor's organization.
     *
     * @param actorId the signed-in person
     * @return the organization and its current setting
     */
    @Transactional(readOnly = true)
    public OrganizationMascotSettingResponse mine(UUID actorId) {
        Organization organization = authorizedOrganization(actorId, UsersPermissions.ORGANIZATION_READ);
        return view(organization);
    }

    /**
     * Changes the mascot setting of the actor's organization.
     *
     * @param actorId the signed-in person
     * @param request the new setting
     * @return the organization and its updated setting
     */
    @Transactional
    public OrganizationMascotSettingResponse updateMine(UUID actorId, MascotSetting request) {
        Organization organization = authorizedOrganization(actorId, UsersPermissions.ORGANIZATION_WRITE);
        organization.changeMascot(request.mascot(), request.onSignIn(), request.forStudents(), request.forStaff());
        organizations.save(organization);
        return view(organization);
    }

    private Organization authorizedOrganization(UUID actorId, String permission) {
        EffectivePermissionService.Snapshot actor = permissions.snapshot(actorId)
                .orElseThrow(ApiException::accessDenied);
        if (actor.organizationId() == null || !actor.permissions().contains(permission)) {
            throw ApiException.accessDenied();
        }
        return organizations.findById(actor.organizationId()).orElseThrow(ApiException::routeNotFound);
    }

    private static OrganizationMascotSettingResponse view(Organization organization) {
        return new OrganizationMascotSettingResponse(organization.getId(), organization.getMascot(),
                organization.isMascotOnSignIn(), organization.isMascotForStudents(), organization.isMascotForStaff());
    }
}
