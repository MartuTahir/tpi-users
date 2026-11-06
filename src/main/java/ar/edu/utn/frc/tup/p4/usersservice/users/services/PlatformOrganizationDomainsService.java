package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/** Reads an organization's signup domains from Backoffice. */
@Service
public class PlatformOrganizationDomainsService {

    /** Organization persistence, used to answer 404 for an unknown organization. */
    private final OrganizationRepository organizations;
    /** Permission check shared with the other platform organization use cases. */
    private final PlatformOrganizationSupport support;
    /** Reads the effective list from Backoffice, with its cache. */
    private final InstitutionalDomainsProvider domains;

    /**
     * Creates the service.
     *
     * @param organizationRepository organization persistence
     * @param platformSupport permission check
     * @param domainsProvider effective list reader
     */
    public PlatformOrganizationDomainsService(OrganizationRepository organizationRepository,
                                              PlatformOrganizationSupport platformSupport,
                                              InstitutionalDomainsProvider domainsProvider) {
        this.organizations = organizationRepository;
        this.support = platformSupport;
        this.domains = domainsProvider;
    }

    /**
     * Reads the accepted signup domains of an organization.
     *
     * @param actorId authenticated platform actor
     * @param organizationId organization to read
     * @return the domains; empty means unrestricted
     */
    @Transactional(readOnly = true)
    public List<String> read(UUID actorId, UUID organizationId) {
        support.require(actorId, UsersPermissions.PLATFORM_ORGANIZATION_READ);
        organizations.findById(organizationId).orElseThrow(ApiException::routeNotFound);
        return domains.domains(organizationId);
    }
}
