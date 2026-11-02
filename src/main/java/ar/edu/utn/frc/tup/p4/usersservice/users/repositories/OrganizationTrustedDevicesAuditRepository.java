package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.OrganizationTrustedDevicesAuditEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

/** Persistence for the append-only audit of the trusted-devices maximum. */
public interface OrganizationTrustedDevicesAuditRepository
        extends JpaRepository<OrganizationTrustedDevicesAuditEntry, UUID> {

    /**
     * @param organizationId the organization
     * @return its changes, oldest first
     */
    List<OrganizationTrustedDevicesAuditEntry> findByOrganizationIdOrderByCreatedAtAsc(UUID organizationId);
}
