package ar.edu.utn.frc.tup.p4.usersservice.auth.store;

import java.util.UUID;

/**
 * The one door the privacy module uses to reach personal data held by the
 * auth module ephemeral stores (sessions, trusted devices). All of it is
 * category A: erasure deletes it physically and at once.
 */
public interface AuthPersonalDataPort {

    /**
     * Physically removes every ephemeral personal key of the person.
     * Idempotent: running it twice is a no-op.
     *
     * @param userId the person whose ephemeral auth data is erased
     * @return how many items were removed (sessions + trusted devices)
     */
    int eraseEphemeralData(UUID userId);

    /**
     * Counts the ephemeral items held for the person without touching them.
     * Used by the dry-run and by the per-service inventory.
     *
     * @param userId the person
     * @return sessions + trusted devices currently held
     */
    int countEphemeralData(UUID userId);

    /**
     * Whether the person has an authenticator app (TOTP) enabled. Resolvers
     * of data requests must; the e-mail code does not count.
     *
     * @param userId the person
     * @return true when TOTP is active
     */
    boolean isTotpActive(UUID userId);
}
