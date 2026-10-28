package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import java.util.UUID;

/** Permission boundary for temporary organization support access. */
public interface SupportGrantPermissionChecker {

    /**
     * Requires permission to create or revoke support grants.
     *
     * @param platformActorId platform account performing the operation
     */
    void requireManage(UUID platformActorId);

    /**
     * Requires permission to use support access for the organization.
     *
     * @param platformActorId platform account receiving support access
     * @param organizationId organization granted by the support record
     */
    void requireUse(UUID platformActorId, UUID organizationId);
}
