package ar.edu.utn.frc.tup.p4.authz;

import java.util.UUID;

/** @deprecated Implement {@link SupportGrantPermissionChecker} and check Users on every request. */
@Deprecated
@FunctionalInterface
public interface SupportAccessChecker extends SupportGrantPermissionChecker {
    boolean allowed(AuthzIdentity identity, UUID resourceOrganizationId);

    @Override
    default boolean hasCurrentGrant(UUID platformUserId, UUID organizationId) {
        var identity = new AuthzIdentity(platformUserId, organizationId, java.util.Set.of(), false,
                true, null, null, null);
        return allowed(identity, organizationId);
    }

    static SupportAccessChecker denyAll() { return (identity, organizationId) -> false; }
}
