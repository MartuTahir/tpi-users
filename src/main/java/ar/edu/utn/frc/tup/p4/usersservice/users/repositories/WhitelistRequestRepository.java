package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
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
}
