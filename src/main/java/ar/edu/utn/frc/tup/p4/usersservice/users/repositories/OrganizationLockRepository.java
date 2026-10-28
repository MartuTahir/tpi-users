package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

/** Locks an organization so changes to its administrators cannot interleave. */
public interface OrganizationLockRepository extends Repository<Organization, UUID> {

    /**
     * Locks the organization until the transaction ends.
     *
     * @param id organization identifier
     * @return the locked organization, or empty when it does not exist
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Organization o where o.id = :id")
    Optional<Organization> lock(@Param("id") UUID id);
}
