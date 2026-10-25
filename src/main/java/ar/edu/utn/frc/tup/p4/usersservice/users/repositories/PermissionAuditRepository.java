package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionAuditEntry;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Persistence for the record of changes to what someone may do. */
public interface PermissionAuditRepository extends JpaRepository<PermissionAuditEntry, UUID> {

    /**
     * Lists the entries about one account.
     *
     * @param targetUserId the account
     * @return its entries
     */
    List<PermissionAuditEntry> findByTargetUserId(UUID targetUserId);

    /**
     * Lists the platform-wide entries of some operations, newest first.
     *
     * @param operations the operations to read
     * @param page how many to read
     * @return the entries
     */
    List<PermissionAuditEntry> findByOrganizationIdIsNullAndOperationInOrderByCreatedAtDesc(
            Collection<String> operations, Pageable page);
}
