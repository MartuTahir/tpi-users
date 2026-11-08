package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import java.util.UUID;

/**
 * Tells whether a student number was retired by an erasure in an
 * organization. The privacy module implements it; registration and the
 * invitation flow only ask, so {@code users/} never depends on {@code privacy/}.
 */
public interface RetiredLegajos {

    /**
     * @param organizationId the organization where the number would be used
     * @param legajo         the student number
     * @return true when an erased account of that organization held it
     */
    boolean isRetired(UUID organizationId, String legajo);
}
