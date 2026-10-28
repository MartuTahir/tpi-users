package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.OrganizationEmailDomainAuditEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/** Persistence for immutable organization email-domain audit rows. */
public interface OrganizationEmailDomainAuditRepository extends JpaRepository<OrganizationEmailDomainAuditEntry, UUID> { }
