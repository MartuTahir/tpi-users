package ar.edu.utn.frc.tup.p4.usersservice.auth.store;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Which browsers each user has logged in from, and which users each browser has
 * served. A browser is identified only by the random id of its {@code fu_did} cookie;
 * nothing here describes the hardware. Every pair expires after the retention that the
 * caller passes, counted from the last login that used it.
 */
@SuppressWarnings("PMD.CommentSize")
public interface DeviceHistoryStore {

    /**
     * Records that a user logged in from a browser. The first time the pair is seen is
     * kept; a later login only extends its life.
     *
     * @param userId the user who logged in
     * @param deviceId the browser's device id
     * @param now the instant of the login
     * @param retention how long the pair lives from now
     */
    void record(UUID userId, String deviceId, Instant now, Duration retention);

    /**
     * Lists the browsers of a user that have not expired.
     *
     * @param userId the user
     * @param now the instant used to tell what has expired
     * @return device id to the first time the pair was seen
     */
    Map<String, Instant> devicesOf(UUID userId, Instant now);

    /**
     * Lists the users of a browser that have not expired.
     *
     * @param deviceId the browser's device id
     * @param now the instant used to tell what has expired
     * @return user id to the first time the pair was seen
     */
    Map<UUID, Instant> usersOf(String deviceId, Instant now);
}
