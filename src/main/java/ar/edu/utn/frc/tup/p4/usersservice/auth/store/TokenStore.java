package ar.edu.utn.frc.tup.p4.usersservice.auth.store;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/** Redis persistence contract exposed to the authentication domain. */
// Comments kept whole: the javadoc here carries either one @param per
// component or the decision record behind the method, and trimming it to six
// lines would drop exactly what stops the next edit from breaking it.
@SuppressWarnings("PMD.CommentSize")
public interface TokenStore {

    /**
     * Writes the CURRENT session id, with an expiry.
     *
     * <p>The key used to be written without one. Redis is the session registry
     * here and not a cache, so it must outlive every credential that can refer
     * to it — but "no expiry" is not the way to get that: it leaves one key per
     * person who ever logged in and never logged out, for as long as the
     * instance lives, and the AOF makes them survive restarts too.
     *
     * <p>The right bound is the refresh lifetime: a refresh token is the
     * longest-lived thing that can name this session, so a session nobody has
     * refreshed in that long cannot be reached by anything. See
     * {@link #touchSession} for how the window slides.
     *
     * @param userId the id of the session owner
     * @param sid    the session id to store
     * @param ttl    the session expiry
     */
    @SuppressWarnings("PMD.CommentSize") // DEC-22 rationale exceeds PMD's 6-line cap
    void saveSession(UUID userId, String sid, Duration ttl);

    /**
     * Extends the expiry WITHOUT touching the sid — EXPIRE, never SET.
     *
     * <p>DEC-22 says login is the only operation that writes {@code session:},
     * and that still holds: this does not write a session id, so the single
     * session invariant is untouched. It only keeps an active session from
     * expiring underneath a refresh chain that is still being used.
     *
     * @param userId the id of the session owner
     * @param ttl    the new session expiry
     */
    @SuppressWarnings("PMD.CommentSize") // DEC-22 rationale exceeds PMD's 6-line cap
    void touchSession(UUID userId, Duration ttl);

    /**
     * Returns the current session id of a user, if one exists.
     *
     * @param userId the id of the session owner
     * @return the session id, or empty when the user has no session
     */
    Optional<String> findSessionId(UUID userId);

    /**
     * Removes the session of a user.
     *
     * @param userId the id of the session owner
     */
    void deleteSession(UUID userId);

    record RefreshData(UUID userId, String sid, String familyId) {
    }

    /**
     * Stores a refresh token.
     *
     * @param jti  the refresh token id
     * @param data the session and family data it refers to
     * @param ttl  the refresh token expiry
     */
    void saveRefresh(String jti, RefreshData data, Duration ttl);

    /**
     * Returns the refresh data for a token, if it is still valid.
     *
     * @param jti the refresh token id
     * @return the refresh data, or empty when the token is unknown
     */
    Optional<RefreshData> refresh(String jti);

    /**
     * Revokes a single refresh token.
     *
     * @param jti the refresh token id
     */
    void revokeRefresh(String jti);

    /**
     * Outcome of {@link #rotateRefresh}: which of the three things that can
     * happen to a refresh token presented for rotation actually happened.
     */
    sealed interface RotationResult {

        /**
         * This caller consumed the token and is the only one that may issue its successor.
         *
         * @param data the session and family data the token referred to
         */
        record Rotated(RefreshData data) implements RotationResult {
        }

        /**
         * The token had already been rotated: somebody is replaying it.
         *
         * @param familyId the family the replayed token belongs to
         */
        record Reused(String familyId) implements RotationResult {
        }

        /** The token does not exist or has expired. */
        record Unknown() implements RotationResult {
        }
    }

    /**
     * Consumes a refresh token so that only ONE caller can ever rotate it.
     *
     * <p>Reading the token, deleting it and leaving the "already rotated" marker
     * are a single atomic step. Done as separate calls, two concurrent requests
     * with the same token both pass the checks and both get a new pair, which
     * defeats reuse detection.
     *
     * @param jti       the refresh token id
     * @param markerTtl how long the "already rotated" marker is kept
     * @return whether the token was rotated, replayed or is unknown
     */
    RotationResult rotateRefresh(String jti, Duration markerTtl);

    /**
     * Revokes the whole token family.
     *
     * @param familyId the id of the token family
     */
    void revokeFamily(String familyId);

    /**
     * Whether the token family has been revoked.
     *
     * @param familyId the id of the token family
     * @return true when the family is revoked
     */
    boolean isFamilyRevoked(String familyId);

    /**
     * Checks a progressive-lockout rate limit and, when allowed, counts this
     * attempt against it. {@code bucket} separates namespaces so unrelated
     * limits never share a budget or a lock.
     *
     * <p>While a previous offense's lock is still active, this does NOT touch
     * the counter and returns that lock's real remaining time. Otherwise it
     * increments the counter; exceeding {@code max} within {@code window}
     * strikes the bucket, sets a new lock whose duration doubles with each
     * remembered strike (capped).
     *
     * <p>{@code resetOnLock} decides what happens to the budget. With
     * {@code true} the counter resets on each lock, so the full budget is back
     * once the lock expires: only for budgets with a success signal that
     * clears them (login). With {@code false} the budget stays spent until the
     * window ends, so every attempt after a lock strikes again: budgets that
     * send an e-mail per attempt keep the old per-window bound.
     *
     * @param bucket      the namespace of the limit, e.g. {@code "login"}
     * @param key         the value being limited, usually an e-mail
     * @param window      the counting window
     * @param max         attempts allowed within {@code window} before locking
     * @param resetOnLock whether a lock hands the full budget back
     * @return empty when the attempt is allowed, or the lock's remaining time
     */
    Optional<Duration> checkRateLimit(String bucket, String key, Duration window, int max,
                                      boolean resetOnLock);

    /**
     * Clears the counter, strikes and lock of a bucket for a key. Used on a
     * success signal a budget has (e.g. a correct password); budgets with no
     * such signal let strikes expire via TTL instead.
     *
     * @param bucket the namespace of the limit
     * @param key    the value being cleared
     */
    void clearRateLimit(String bucket, String key);
}
