package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationEmailDomainsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** Reads organization email-domain settings using the actor's own scope. */
@Service
public class OrganizationEmailDomainsService {

    /** Effective permission snapshots used to identify and authorize the caller. */
    private final EffectivePermissionService permissions;

    /** Organization settings source. */
    private final OrganizationRepository organizations;

    /**
     * Creates the query service.
     *
     * @param effectivePermissions effective caller permissions
     * @param organizationRepository organization settings source
     */
    public OrganizationEmailDomainsService(EffectivePermissionService effectivePermissions,
                                           OrganizationRepository organizationRepository) {
        this.permissions = effectivePermissions;
        this.organizations = organizationRepository;
    }

    /** Reads the caller's organization policy.
     * @param actorId authenticated person
     * @return the policy in the person's organization
     */
    @Transactional(readOnly = true)
    public OrganizationEmailDomainsResponse mine(UUID actorId) {
        EffectivePermissionService.Snapshot actor = permissions.snapshot(actorId)
                .orElseThrow(ApiException::accessDenied);
        UUID organizationId = actor.organizationId();
        if (organizationId == null || !actor.permissions().contains(UsersPermissions.ORGANIZATION_READ)) {
            throw ApiException.accessDenied();
        }
        Organization organization = organizations.findById(organizationId)
                .orElseThrow(ApiException::routeNotFound);
        return new OrganizationEmailDomainsResponse(organizationId, organization.getAllowedEmailDomains());
    }
}
