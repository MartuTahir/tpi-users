package ar.edu.utn.frc.tup.p4.usersservice.shared.organizations;

import java.util.UUID;

/** Shared cache of organization lifecycle state for the gateway and services. */
public interface OrganizationStatusStore {

    /**
     * Persists the live state without an expiration.
     *
     * @param organizationId organization whose state is stored
     * @param status current lifecycle state, either {@code ACTIVE} or
     *               {@code SUSPENDED}
     */
    void write(UUID organizationId, String status);
}
