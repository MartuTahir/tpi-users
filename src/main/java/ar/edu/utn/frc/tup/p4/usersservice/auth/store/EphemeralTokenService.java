package ar.edu.utn.frc.tup.p4.usersservice.auth.store;

import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.Optional;

/**
 * THE boundary from {@code users/} into {@code auth/} — SPEC §5, and §5.3 rule
 * U4 makes it the only interface {@code users/} may import from {@code auth/}.
 * Everything {@code users/} needs from the ephemeral (Redis) side arrives
 * through here, so the rule stays checkable by a single assertion instead of a
 * list of forbidden packages that every new {@code auth/} package escapes.
 */
public interface EphemeralTokenService {

    /**
     * Stores a value under the key with a time-to-live.
     *
     * @param key the storage key
     * @param value the value to store
     * @param ttl the time-to-live of the entry
     */
    void save(String key, String value, Duration ttl);

    /**
     * Reads and deletes a token atomically.
     *
     * @param key the storage key
     * @return the stored value, or an empty {@code Optional} when it is gone
     */
    Optional<String> consume(String key);

    /**
     * Reads a token without deleting it.
     *
     * @param key the storage key
     * @return the stored value, or an empty {@code Optional} when it is absent
     */
    Optional<String> find(String key);

    /**
     * Replaces the value only while it is exactly {@code expected}, keeping
     * its remaining TTL; never recreates a consumed or revoked key.
     * @param key the storage key
     * @param expected the value the caller read
     * @param value the new value
     * @return whether the value was replaced
     */
    boolean replaceIfUnchanged(String key, String expected, String value);

    /**
     * Verifies and CONSUMES {@code userId}'s single-use second factor, throwing if
     * it does not match. The strategy (e-mail OTP, TOTP later) stays private to
     * {@code auth/}; {@code users/} never learns which one is in play.
     *
     * @param userId the user proving the second factor
     * @param code the code supplied by the user
     */
    void verifySecondFactor(UUID userId, String code);

    /**
     * Deletes all sessions owned by {@code userId}. Deactivation and role
     * change close every active device; logout closes one session directly
     * through {@link TokenStore}.
     *
     * @param userId the id of the user whose sessions are deleted
     */
    void deleteSession(UUID userId);

    // `users/` needs the counter for `/resend-activation`: a PUBLIC endpoint
    // that sends mail, exactly like `/password/reset`, and the only one of the
    // two that had no budget of its own. The gateway's per-IP bucket does not
    // replace it - it protects the service from a flood, not a MAILBOX from
    // being targeted, since changing IP keeps hitting the same address and
    // every request appends a row to `outbox_events`.
    //
    // It lives on this interface rather than letting `users/` reach for
    // `TokenStore`, where the counter actually is: rule U4 makes this the only
    // crossing, and ArchUnit enforces it. Same shape as deleteSession - a
    // capability `users/` needs, exposed here, implemented by delegating
    // inside `auth/`. It delegates without resetOnLock: no budget here has a
    // success signal to clear it.
    /**
     * Progressive-lockout rate limit, delegating to TokenStore.
     * @param bucket namespace, so two limits never share a budget
     * @param key the value being limited
     * @param window the counting window
     * @param max attempts allowed within {@code window} before locking
     * @return empty when allowed, or the lock's remaining time
     */
    Optional<Duration> checkRateLimit(String bucket, String key, Duration window, int max);

    /**
     * Atomically increments a counter, applying its TTL on creation.
     * @param key the counter key
     * @param ttl the time-to-live applied when the counter is created
     * @return the counter value AFTER this increment
     */
    long increment(String key, Duration ttl);

    // A missing (expired) or non-positive counter is left as it is, never
    // recreated, so a refund cannot leave a key behind without a TTL.
    /**
     * Atomically gives back one unit of a counter made by {@link #increment}.
     * @param key the counter key
     * @return the value AFTER this decrement, or -1 when nothing was decremented
     *         (the counter was missing, zero or not a number)
     */
    long decrement(String key);

    /**
     * Deletes a value. Idempotent: deleting a missing key is a no-op.
     *
     * @param key the storage key
     */
    void delete(String key);

    /**
     * Adds a member to a set, setting the set's TTL on every call so the index
     * does not expire while it still has live members.
     *
     * @param key the set key
     * @param member the member to add
     * @param ttl the time-to-live to (re)apply to the set
     */
    void addToSet(String key, String member, Duration ttl);

    /**
     * Reads every member of a set, for revocation by secondary index.
     *
     * @param key the set key
     * @return the members, never {@code null}
     */
    Set<String> members(String key);

    /**
     * Removes a member from a set. Idempotent.
     *
     * @param key the set key
     * @param member the member to remove
     */
    void removeFromSet(String key, String member);

    /**
     * Generates a six-digit code without resetting the failed attempt counter.
     * Delegates to the shared OTP engine.
     *
     * @param key the Redis key the code is stored under
     * @param ttl how long the code stays valid
     * @return the generated code
     */
    String generateOneTimeCode(String key, Duration ttl);

    /**
     * Verifies and consumes a six-digit code. A wrong, expired or exhausted
     * code fails the same way. Delegates to the shared OTP engine.
     *
     * @param key the Redis key the code was stored under
     * @param code the code supplied by the caller
     */
    void verifyOneTimeCode(String key, String code);
}
