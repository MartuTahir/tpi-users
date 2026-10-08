package ar.edu.utn.frc.tup.p4.usersservice.auth.store;

import java.util.UUID;

/** Redis boundary for per-attempt assessment-token liveness markers. */
public interface AssessmentRevocationStore {

    /** The shared gateway key prefix, kept in one place. */
    String KEY_PREFIX = "assessment:";

    /**
     * Makes an attempt alive through the supplied absolute expiry.
     *
     * @param attemptId attempt identifier in the token's {@code aid} claim
     * @param expiryEpochSeconds latest authorized expiry as epoch seconds
     * @param ttlSeconds lifetime from now, in whole seconds
     */
    void authorize(UUID attemptId, long expiryEpochSeconds, long ttlSeconds);

    /**
     * Deletes the liveness marker; absence is an idempotent success.
     *
     * @param attemptId attempt identifier
     */
    void revoke(UUID attemptId);

    /**
     * Returns the Redis key for an attempt in canonical UUID form.
     *
     * @param attemptId attempt identifier
     * @return prefixed canonical UUID key
     */
    static String key(UUID attemptId) {
        return KEY_PREFIX + attemptId.toString();
    }
}
