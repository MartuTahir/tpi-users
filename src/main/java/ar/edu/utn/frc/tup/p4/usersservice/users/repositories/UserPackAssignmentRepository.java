package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.UserPackAssignment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

/** Persistence for the packs given to accounts. */
public interface UserPackAssignmentRepository extends JpaRepository<UserPackAssignment, UserPackAssignment.Key> {

    /**
     * Lists what an account was given.
     *
     * @param userId the account
     * @return its assignments
     */
    List<UserPackAssignment> findByUserId(UUID userId);

    /**
     * Lists the accounts that hold a pack.
     *
     * @param packId the pack
     * @return the accounts holding it
     */
    @Query("select a.userId from UserPackAssignment a where a.packId = :packId")
    List<UUID> findUserIdsByPackId(@Param("packId") UUID packId);

    /**
     * Counts the accounts that hold a pack.
     *
     * @param packId the pack
     * @return how many accounts hold it
     */
    long countByPackId(UUID packId);
}
