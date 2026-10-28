package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.OrganizationBrandingAuditEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/** Persistence for immutable organization branding audit rows. */
public interface OrganizationBrandingAuditRepository extends JpaRepository<OrganizationBrandingAuditEntry, UUID> { }
