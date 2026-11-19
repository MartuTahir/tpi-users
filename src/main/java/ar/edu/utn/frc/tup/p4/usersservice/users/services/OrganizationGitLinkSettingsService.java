package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GitLinkSetting;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationGitLinkSettingResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

/** Reads and changes Git-link requirements for an organization. */
@Service
public class OrganizationGitLinkSettingsService {

    /** Snapshot of what the actor may do in its organization. */
    private final EffectivePermissionService permissions;

    /** Organization rows that carry the rule. */
    private final OrganizationRepository organizations;

    /**
     * Creates the service.
     *
     * @param permissionService snapshot of what the actor may do
     * @param organizationRepository organization rows that carry the rule
     */
    public OrganizationGitLinkSettingsService(EffectivePermissionService permissionService,
                                              OrganizationRepository organizationRepository) {
        this.permissions = permissionService;
        this.organizations = organizationRepository;
    }

    /**
     * Reads the rule of the actor's organization.
     *
     * @param actorId the signed-in person
     * @return the organization and its current requirement
     */
    @Transactional(readOnly = true)
    public OrganizationGitLinkSettingResponse mine(UUID actorId) {
        Organization organization = authorizedOrganization(actorId, UsersPermissions.ORGANIZATION_READ);
        return view(organization);
    }

    /**
     * Changes the rule of the actor's organization.
     *
     * @param actorId the signed-in person
     * @param request the new requirement
     * @return the organization and its updated requirement
     */
    @Transactional
    public OrganizationGitLinkSettingResponse updateMine(UUID actorId, GitLinkSetting request) {
        Organization organization = authorizedOrganization(actorId, UsersPermissions.ORGANIZATION_WRITE);
        organization.setGitLinkRequired(request.gitLinkRequired());
        organizations.save(organization);
        return view(organization);
    }

    /**
     * Reads the rule of any organization, as a platform operator.
     *
     * @param actorId the signed-in person
     * @param organizationId the target organization
     * @return the organization and its current requirement
     */
    @Transactional(readOnly = true)
    public OrganizationGitLinkSettingResponse platform(UUID actorId, UUID organizationId) {
        requirePlatformPermission(actorId, UsersPermissions.PLATFORM_ORGANIZATION_READ);
        Organization organization = organizations.findById(organizationId).orElseThrow(ApiException::routeNotFound);
        return view(organization);
    }

    /**
     * Changes the rule of any organization, as a platform operator.
     *
     * @param actorId the signed-in person
     * @param organizationId the target organization
     * @param request the new requirement
     * @return the organization and its updated requirement
     */
    @Transactional
    public OrganizationGitLinkSettingResponse updatePlatform(UUID actorId, UUID organizationId,
                                                              GitLinkSetting request) {
        requirePlatformPermission(actorId, UsersPermissions.PLATFORM_ORGANIZATION_WRITE);
        Organization organization = organizations.findByIdForUpdate(organizationId)
                .orElseThrow(ApiException::routeNotFound);
        organization.setGitLinkRequired(request.gitLinkRequired());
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

    private static OrganizationGitLinkSettingResponse view(Organization organization) {
        return new OrganizationGitLinkSettingResponse(organization.getId(), organization.isGitLinkRequired());
    }
}
