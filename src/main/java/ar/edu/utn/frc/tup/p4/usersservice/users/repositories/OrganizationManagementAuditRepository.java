package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.OrganizationManagementAuditEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/** Persistence for the append-only platform organization audit. */
public interface OrganizationManagementAuditRepository extends JpaRepository<OrganizationManagementAuditEntry, UUID> {
}
