package ar.edu.utn.frc.tup.p4.usersservice.auth.store;

import java.util.UUID;

/** Redis boundary for per-token agent liveness markers, read by the gateway on every call. */
@SuppressWarnings("PMD.CommentSize")
public interface AgentRevocationStore {

    /** The shared gateway key prefix, kept in one place. */
    String KEY_PREFIX = "agent:";

    /**
     * Makes a token alive through the supplied absolute expiry.
     *
     * @param patId token id, the {@code pat_id} claim
     * @param expiryEpochSeconds latest authorized expiry as epoch seconds
     * @param ttlSeconds lifetime from now, in whole seconds
     */
    void authorize(UUID patId, long expiryEpochSeconds, long ttlSeconds);

    /**
     * Deletes the liveness marker; absence is an idempotent success.
     *
     * @param patId token id
     */
    void revoke(UUID patId);

    /**
     * Returns the Redis key for a token in canonical UUID form.
     *
     * @param patId token id
     * @return prefixed canonical UUID key
     */
    static String key(UUID patId) {
        return KEY_PREFIX + patId.toString();
    }
}
