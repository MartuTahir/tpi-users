package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationServiceLookupResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

/** Reads the identity of one organization for service-to-service callers. */
@Service
public class OrganizationServiceLookupService {

    /** Organization rows. */
    private final OrganizationRepository organizations;

    /**
     * Creates the service.
     *
     * @param organizationRepository organization rows
     */
    public OrganizationServiceLookupService(OrganizationRepository organizationRepository) {
        this.organizations = organizationRepository;
    }

    /**
     * Looks an organization up by id, in any status. Another organization's id
     * answers like an unknown one (P9).
     *
     * @param organizationId the requested organization
     * @param contextOrganizationId organization of the gateway context
     * @return the organization identity
     */
    @Transactional(readOnly = true)
    public OrganizationServiceLookupResponse lookup(UUID organizationId, UUID contextOrganizationId) {
        if (organizationId == null || !organizationId.equals(contextOrganizationId)) {
            throw ApiException.routeNotFound();
        }
        Organization organization = organizations.findById(organizationId).orElseThrow(ApiException::routeNotFound);
        return new OrganizationServiceLookupResponse(organization.getId(), organization.getSlug(),
                organization.getName(), organization.getDisplayName(), organization.getStatus().name());
    }
}
