package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Typed projection for the grouped latest login timestamp per user.
 */
public interface LastLoginProjection {

    /**
     * Returns the user identifier.
     *
     * @return the user id
     */
    UUID getUserId();

    /**
     * Returns the latest recorded login timestamp for the user.
     *
     * @return the latest login instant
     */
    Instant getLastLoginAt();
}
