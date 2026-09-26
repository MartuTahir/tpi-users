package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence access for whitelist join requests.
 */
public interface WhitelistRequestRepository extends JpaRepository<WhitelistRequest, UUID> {

    /**
     * Lists requests in the given review status.
     *
     * @param status the request status to filter by
     * @return matching requests
     */
    List<WhitelistRequest> findAllByStatus(RequestStatus status);

    /**
     * Lists requests submitted by the given user.
     *
     * @param requestedBy the requester's user id
     * @return matching requests
     */
    List<WhitelistRequest> findAllByRequestedBy(UUID requestedBy);

    /**
     * Loads a request under a write lock, so a second admin resolving the same
     * request waits and then sees it already resolved.
     *
     * @param id the request id
     * @return the locked request, or empty when it does not exist
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from WhitelistRequest r where r.id = :id")
    Optional<WhitelistRequest> findByIdForUpdate(@Param("id") UUID id);
}
