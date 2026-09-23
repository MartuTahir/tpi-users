package ar.edu.utn.frc.tup.p4.usersservice.auth.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.ServiceClient;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

/**
 * Persistence access for machine-to-machine service clients.
 */
public interface ServiceClientRepository extends JpaRepository<ServiceClient, UUID> {

    /**
     * Finds an active client by its public client id.
     *
     * @param clientId the public client identifier
     * @return the client when found and not soft-deleted
     */
    Optional<ServiceClient> findByClientIdAndDeletedAtIsNull(String clientId);
}
