package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.SupportGrant;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;
import java.util.UUID;

/** Persistence for temporary support grants. */
public interface SupportGrantRepository extends JpaRepository<SupportGrant, UUID> {

    /**
     * Locks a grant while it is issued or revoked.
     *
     * @param id grant identifier
     * @return the locked grant, if it exists
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select grant from SupportGrant grant where grant.id = :id")
    Optional<SupportGrant> findByIdForUpdate(UUID id);

    /**
     * Locks a grant scoped to the authenticated platform person.
     *
     * @param id grant identifier
     * @param platformUserId authenticated platform account identifier
     * @return the locked owned grant, if it exists
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select grant from SupportGrant grant where grant.id = :id and grant.platformUserId = :platformUserId")
    Optional<SupportGrant> findByIdAndPlatformUserIdForUpdate(UUID id, UUID platformUserId);
}
