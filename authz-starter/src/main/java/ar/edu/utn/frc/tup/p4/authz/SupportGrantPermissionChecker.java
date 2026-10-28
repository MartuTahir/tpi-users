package ar.edu.utn.frc.tup.p4.authz;

import java.util.UUID;

/**
 * Host adapter for Users' current support-grant check. Implementations must query current grant
 * state (including expiry and revocation) and must not authorize from a local positive cache.
 */
@FunctionalInterface
public interface SupportGrantPermissionChecker {
    boolean hasCurrentGrant(UUID platformUserId, UUID organizationId);

    static SupportGrantPermissionChecker denyAll() { return (userId, organizationId) -> false; }
}
