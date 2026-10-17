package ar.edu.utn.frc.tup.p4.authz;

import java.util.Set;
import java.util.UUID;

/** Organization and attribution data that must be persisted with a queued job or callback. */
public record OrganizationJobContext(UUID organizationId, UUID actorUserId,
                                     Set<UUID> resourceIds, String idempotencyKey) {
    public OrganizationJobContext {
        java.util.Objects.requireNonNull(organizationId, "organizationId");
        resourceIds = Set.copyOf(java.util.Objects.requireNonNull(resourceIds, "resourceIds"));
        if (resourceIds.isEmpty()) {
            throw new IllegalArgumentException("At least one resource id is required");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency key is required");
        }
    }
}
