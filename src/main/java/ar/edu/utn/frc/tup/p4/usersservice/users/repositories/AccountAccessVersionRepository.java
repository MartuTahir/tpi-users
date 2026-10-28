package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.AccountAccessVersion;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

/** Persistence for the version of each account's effective permissions. */
public interface AccountAccessVersionRepository extends JpaRepository<AccountAccessVersion, UUID> {

    /**
     * Locks the version row of an account while it advances.
     *
     * @param userId the account
     * @return the locked row, or empty when it has not started
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from AccountAccessVersion v where v.userId = :userId")
    Optional<AccountAccessVersion> findForUpdate(@Param("userId") UUID userId);
}
