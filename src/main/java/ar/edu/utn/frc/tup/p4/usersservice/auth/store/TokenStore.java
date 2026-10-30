package ar.edu.utn.frc.tup.p4.usersservice.auth.store;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Redis persistence contract exposed to the authentication domain. */
// Comments kept whole: the javadoc here carries either one @param per
// component or the decision record behind the method, and trimming it to six
// lines would drop exactly what stops the next edit from breaking it.
@SuppressWarnings("PMD.CommentSize")
public interface TokenStore {

    /**
     * Metadata kept for each independently revocable session.
     * @param sid session identifier
     * @param familyId refresh-token family identifier
     * @param userAgent raw client user agent
     * @param ipAddress client IP address
     * @param country approximate country code
     * @param city approximate city
     * @param startedAt session creation time
     * @param lastUsedAt latest known use time
     * @param epoch authority snapshot that issued the session
     */
    record SessionData(String sid, String familyId, String userAgent, String ipAddress,
                       String country, String city, Instant startedAt, Instant lastUsedAt, long epoch) {
        /** @param expected committed authority
         * @return whether this session belongs to that authority snapshot
         */
        public boolean matchesEpoch(long expected) {
            return epoch >= 0 && epoch == expected;
        }

        /** Updates activity without upgrading the original authority snapshot.
         * @param activeFamily family supplied by the refresh, or null to preserve it
         * @param usedAt latest activity time
         * @return updated immutable metadata
         */
        public SessionData touched(String activeFamily, Instant usedAt) {
            return new SessionData(sid, activeFamily == null ? familyId : activeFamily,
                    userAgent, ipAddress, country, city, startedAt, usedAt, epoch);
        }
    }

    /**
     * Stores one active session without replacing the user's other sessions.
     * @param userId session owner
     * @param session metadata to store
     * @param ttl session lifetime
     */
    void saveSession(UUID userId, SessionData session, Duration ttl);

    /** Requires a current committed epoch before issuing or extending credentials.
     * @param userId owner
     * @param sid exact session, or null before initial issuance
     * @param epoch epoch of the claims being signed
     */
    void requireAuthority(UUID userId, String sid, long epoch);

    /**
     * Compatibility helper that writes one session id with an expiry.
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
     * Extends one session's expiry and records its latest known use.
     *
     * It keeps an active session from expiring underneath a refresh chain that
     * is still being used without changing its identifier.
     *
     * @param userId the id of the session owner
     * @param sid the session whose expiry is extended
     * @param ttl    the new session expiry
     */
    @SuppressWarnings("PMD.CommentSize") // DEC-22 rationale exceeds PMD's 6-line cap
    void touchSession(UUID userId, String sid, Duration ttl);

    /**
     * Extends a session and supplies its refresh family when a legacy session
     * is migrated to the per-session layout.
     *
     * @param userId the id of the session owner
     * @param sid the session whose expiry is extended
     * @param familyId refresh-token family currently being used
     * @param ttl the new session expiry
     */
    default void touchSession(UUID userId, String sid, String familyId, Duration ttl) {
        touchSession(userId, sid, ttl);
    }

    /**
     * Finds one session owned by the supplied user.
     * @param userId session owner
     * @param sid session identifier
     * @return session metadata, or empty when it is not active
     */
    Optional<SessionData> findSession(UUID userId, String sid);

    /**
     * Lists every non-expired session owned by the supplied user.
     * @param userId session owner
     * @return active session metadata
     */
    List<SessionData> findSessions(UUID userId);

    /**
     * Removes one session owned by the supplied user.
     * @param userId session owner
     * @param sid session identifier
     */
    void deleteSession(UUID userId, String sid);

    /**
     * Revokes one browser session and the refresh family linked to it.
     * Support entry uses this when it replaces either a platform or support SID.
     * @param userId session owner
     * @param sid session identifier from the validated current token
     */
    default void revokeSessionAndFamily(UUID userId, String sid) {
        if (sid == null || sid.isBlank()) {
            return;
        }
        findSession(userId, sid).map(SessionData::familyId)
                .filter(familyId -> familyId != null && !familyId.isBlank())
                .ifPresent(this::revokeFamily);
        deleteSession(userId, sid);
    }

    /**
     * Returns the most recently active session id of a user, for compatibility
     * with callers that predate the concurrent-session list.
     *
     * @param userId the id of the session owner
     * @return the newest session id, or empty when the user has no session
     */
    Optional<String> findSessionId(UUID userId);

    /**
     * Removes the session of a user.
     *
     * @param userId the id of the session owner
     */
    void deleteSession(UUID userId);

    record RefreshData(UUID userId, String sid, String familyId, UUID organizationId) {
        /** Preserves the constructor for platform refresh sessions.
         *
         * @param ownerId session owner
         * @param sessionId session identifier
         * @param refreshFamilyId refresh-token family identifier
         */
        public RefreshData(UUID ownerId, String sessionId, String refreshFamilyId) {
            this(ownerId, sessionId, refreshFamilyId, null);
        }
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
     * The token was rotated moments ago and its successor has not been used
     * yet: the caller lost a concurrent race or never received the response
     * (a reload mid-request). It gets the same successor, so the family still
     * has a single live refresh token.
     *
     * @param data         the session and family data the token referred to
     * @param successorJti the refresh token the first rotation issued
     */
        record Retried(RefreshData data, String successorJti) implements RotationResult {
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
     * <p>For {@code grace} after a rotation, presenting the same token again
     * answers {@link RotationResult.Retried} with {@code successorJti} while
     * that successor has not been rotated itself. Past the grace, or once the
     * successor was used, it is {@link RotationResult.Reused}.
     *
     * @param jti          the refresh token id
     * @param successorJti the id the caller will issue if this call rotates the token
     * @param markerTtl    how long the "already rotated" marker is kept
     * @param grace        how long a retry may still receive the successor; zero disables it
     * @return whether the token was rotated, retried, replayed or is unknown
     */
    RotationResult rotateRefresh(String jti, String successorJti, Duration markerTtl, Duration grace);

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
