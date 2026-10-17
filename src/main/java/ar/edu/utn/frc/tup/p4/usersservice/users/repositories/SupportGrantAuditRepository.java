package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.SupportGrantAudit;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/** Persistence for append-only support grant audit records. */
public interface SupportGrantAuditRepository extends JpaRepository<SupportGrantAudit, UUID> {
}
