package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.TrustedDeviceLimitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationTrustedDevicesSettingResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.TrustedDevicesSetting;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

/** Reads and changes the maximum of trusted devices of an organization. */
@Service
public class OrganizationTrustedDevicesSettingsService {

    /** Snapshot of what the actor may do in its organization. */
    private final EffectivePermissionService permissions;

    /** Organization rows that carry the value. */
    private final OrganizationRepository organizations;

    /** The platform limit, for an organization without a value of its own. */
    private final TrustedDeviceLimitProvider platformLimit;

    /**
     * Creates the service.
     *
     * @param permissionService snapshot of what the actor may do
     * @param organizationRepository organization rows that carry the value
     * @param limitProvider the platform limit
     */
    public OrganizationTrustedDevicesSettingsService(EffectivePermissionService permissionService,
                                                     OrganizationRepository organizationRepository,
                                                     TrustedDeviceLimitProvider limitProvider) {
        this.permissions = permissionService;
        this.organizations = organizationRepository;
        this.platformLimit = limitProvider;
    }

    /**
     * Reads the limit of the actor's organization.
     *
     * @param actorId the signed-in person
     * @return the organization and the limit in force
     */
    @Transactional(readOnly = true)
    public OrganizationTrustedDevicesSettingResponse mine(UUID actorId) {
        return view(authorizedOrganization(actorId, UsersPermissions.ORGANIZATION_READ));
    }

    /**
     * Changes the limit of the actor's organization.
     *
     * @param actorId the signed-in person
     * @param request the new limit
     * @return the organization and the limit in force
     */
    @Transactional
    public OrganizationTrustedDevicesSettingResponse updateMine(UUID actorId, TrustedDevicesSetting request) {
        Organization organization = authorizedOrganization(actorId, UsersPermissions.ORGANIZATION_WRITE);
        organization.setTrustedDevicesMax(request.trustedDevicesMax());
        organizations.save(organization);
        return view(organization);
    }

    /**
     * Reads the limit of any organization, as a platform operator.
     *
     * @param actorId the signed-in person
     * @param organizationId the target organization
     * @return the organization and the limit in force
     */
    @Transactional(readOnly = true)
    public OrganizationTrustedDevicesSettingResponse platform(UUID actorId, UUID organizationId) {
        requirePlatformPermission(actorId, UsersPermissions.PLATFORM_ORGANIZATION_READ);
        return view(organizations.findById(organizationId).orElseThrow(ApiException::routeNotFound));
    }

    /**
     * Changes the limit of any organization, as a platform operator.
     *
     * @param actorId the signed-in person
     * @param organizationId the target organization
     * @param request the new limit
     * @return the organization and the limit in force
     */
    @Transactional
    public OrganizationTrustedDevicesSettingResponse updatePlatform(UUID actorId, UUID organizationId,
                                                                    TrustedDevicesSetting request) {
        requirePlatformPermission(actorId, UsersPermissions.PLATFORM_ORGANIZATION_WRITE);
        Organization organization = organizations.findByIdForUpdate(organizationId)
                .orElseThrow(ApiException::routeNotFound);
        organization.setTrustedDevicesMax(request.trustedDevicesMax());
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

    private void requirePlatformPermission(UUID actorId, String permission) {
        EffectivePermissionService.Snapshot actor = permissions.snapshot(actorId)
                .orElseThrow(ApiException::accessDenied);
        if (actor.organizationId() != null || !actor.permissions().contains(permission)) {
            throw ApiException.accessDenied();
        }
    }

    private OrganizationTrustedDevicesSettingResponse view(Organization organization) {
        Integer own = organization.getTrustedDevicesMax();
        return new OrganizationTrustedDevicesSettingResponse(organization.getId(),
                own == null ? platformLimit.maxDevices() : own);
    }
}
