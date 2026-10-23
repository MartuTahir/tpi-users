package ar.edu.utn.frc.tup.p4.usersservice.auth.store;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * DEC-56: Redis persistence of the trusted devices. Every state change is one atomic
 * script, so two simultaneous logins with the same cookie cannot both win and a revocation
 * cannot interleave with a rotation. All keys are indexed by user: the same browser trusted
 * by two people is two independent entries.
 */
@SuppressWarnings("PMD.CommentSize")
public interface TrustedDeviceStore {

    /** Outcome of presenting a cookie token for rotation. */
    sealed interface Rotation {

        /**
         * The token was valid and has been replaced.
         *
         * @param previous the device as it was before the rotation (needed to undo it)
         * @param current the device now stored, with the new token hash
         */
        record Rotated(TrustedDeviceData previous, TrustedDeviceData current) implements Rotation {
        }

        /**
         * The token had already been rotated, outside the grace window: a replay.
         *
         * @param deviceId the device the old token belonged to
         */
        record Reused(String deviceId) implements Rotation {
        }

        /** The token had been rotated a moment ago: a lost race between two requests. */
        record GraceReplay() implements Rotation {
        }

        /**
         * The device was valid but is no longer among the most recently used ones.
         *
         * @param deviceId the device that was discarded
         */
        record Dropped(String deviceId) implements Rotation {
        }

        /** Unknown, expired, revoked, foreign or from another operating system. */
        record Unknown() implements Rotation {
        }
    }

    /**
     * Presents a cookie token. On success the token is replaced by {@code newTokenHash},
     * the sliding lifetime restarts and the device becomes the most recently used.
     *
     * @param userId the user who passed the password check
     * @param tokenHash SHA-256 of the presented token
     * @param newTokenHash SHA-256 of the token that replaces it
     * @param osFamily operating system of this request, compared with the stored one
     * @param maxDevices the current limit; a device ranked beyond it is discarded
     * @return what happened to the token
     */
    Rotation rotate(UUID userId, String tokenHash, String newTokenHash, String osFamily, int maxDevices);

    /**
     * Undoes a {@link Rotation.Rotated} when the transaction around it fails.
     *
     * @param userId the owner
     * @param rotated the rotation to undo
     */
    void undoRotate(UUID userId, Rotation.Rotated rotated);

    /**
     * Stores a new device, discarding the least recently used ones until at most
     * {@code maxDevices - 1} remain.
     *
     * @param userId the owner
     * @param device the device to store
     * @param maxDevices the current limit (at least 1)
     * @return the ids of the devices that were discarded to make room
     */
    List<String> register(UUID userId, TrustedDeviceData device, int maxDevices);

    /**
     * Discards the least recently used devices beyond {@code maxDevices}.
     *
     * @param userId the owner
     * @param maxDevices the current limit; 0 discards all
     * @return the ids of the devices that were discarded
     */
    List<String> trim(UUID userId, int maxDevices);

    /**
     * @param userId the owner
     * @return the user's devices, most recently used first
     */
    List<TrustedDeviceData> list(UUID userId);

    /**
     * @param userId the owner
     * @param deviceId the device id
     * @return the device, or empty when it is not this user's or has expired
     */
    Optional<TrustedDeviceData> find(UUID userId, String deviceId);

    /**
     * Sets or clears the label of a device. Its lifetime, ranking and token are untouched.
     *
     * @param userId the owner
     * @param deviceId the device id
     * @param name the label, or {@code null} to clear it
     * @return the device as it is now, or empty when it does not exist
     */
    Optional<TrustedDeviceData> rename(UUID userId, String deviceId, String name);

    /**
     * Removes one device and its token.
     *
     * @param userId the owner
     * @param deviceId the device id
     * @return whether it existed
     */
    boolean delete(UUID userId, String deviceId);

    /**
     * Removes every device of a user and records the moment, so a token that was in flight
     * is void too.
     *
     * @param userId the owner
     * @return the ids that were removed
     */
    List<String> revokeAll(UUID userId);
}
