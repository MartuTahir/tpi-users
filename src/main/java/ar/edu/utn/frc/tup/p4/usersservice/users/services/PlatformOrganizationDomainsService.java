package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Reads an organization's signup domains from Backoffice. */
@Service
public class PlatformOrganizationDomainsService {

    /** Logs a Backoffice outage without the organization data. */
    private static final Logger LOG = LoggerFactory.getLogger(PlatformOrganizationDomainsService.class);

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

    /**
     * Reads the domains, or answers empty when Backoffice is down.
     *
     * @param actorId authenticated platform actor
     * @param organizationId organization to read
     * @return the domains, or empty when Backoffice is unavailable
     */
    public Optional<List<String>> readIfAvailable(UUID actorId, UUID organizationId) {
        try {
            return Optional.of(read(actorId, organizationId));
        } catch (ApiException exception) {
            if (exception.getStatus() != HttpStatus.SERVICE_UNAVAILABLE) {
                throw exception;
            }
            LOG.warn("ORGANIZATION_DOMAINS_UNAVAILABLE organization={}", organizationId);
            return Optional.empty();
        }
    }
}
