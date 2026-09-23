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
     * Increments a failure counter within the window.
     *
     * @param key    the counter key
     * @param window the time window
     * @return the counter value after incrementing
     */
    int incrementFailures(String key, Duration window);

    /**
     * Resets a failure counter.
     *
     * @param key the counter key
     */
    void clearFailures(String key);

    /**
     * Generic window-based counter. {@code bucket} separates namespaces so two
     * different limits never share a budget. Returns the value AFTER incrementing.
     *
     * @param bucket the namespace of the counter
     * @param key    the counter key
     * @param window the time window
     * @return the counter value after incrementing
     */
    int incrementUsage(String bucket, String key, Duration window);
}
