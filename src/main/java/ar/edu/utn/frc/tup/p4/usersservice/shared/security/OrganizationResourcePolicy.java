package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Resource ownership boundary without an auth dependency on Users persistence. */
public interface OrganizationResourcePolicy {

    /**
     * Requires that a target user belongs to the caller's trusted organization scope.
     * @param principal gateway-validated caller
     * @param userId persisted target identifier
     * @return the target organization scope, or null for the platform namespace
     */
    UUID requireReadableTarget(GatewayPrincipal principal, UUID userId);

    /**
     * Returns candidate users that belong to the supplied organization namespace.
     * @param organizationId trusted organization scope, or null for platform accounts
     * @param candidateIds identifiers derived from an external service payload
     * @return existing identifiers in the supplied namespace
     */
    List<UUID> existingUserIds(UUID organizationId, Collection<UUID> candidateIds);
}
