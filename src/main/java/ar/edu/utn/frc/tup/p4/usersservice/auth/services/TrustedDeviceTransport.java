package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import java.util.UUID;

/**
 * DEC-56: how the trusted-device cookie of one user reaches and leaves the browser, so the
 * services never see an HTTP type. The cookie of a user can only be named once the user is
 * known, which is after the password check, hence the user id on every call.
 */
@SuppressWarnings("PMD.CommentSize")
public interface TrustedDeviceTransport {

    /** A caller without a browser: it presents nothing and nothing it writes goes anywhere. */
    TrustedDeviceTransport NONE = new TrustedDeviceTransport() {
        @Override
        public String read(UUID userId) {
            return null;
        }

        @Override
        public void write(UUID userId, String token) {
            // No browser to receive it.
        }

        @Override
        public void clear(UUID userId) {
            // No browser to clear.
        }
    };

    /**
     * @param userId the user whose cookie is wanted
     * @return the raw cookie value, or {@code null} when the browser sent none
     */
    String read(UUID userId);

    /**
     * @param userId the user the cookie belongs to
     * @param token the plaintext token to hand to the browser
     */
    void write(UUID userId, String token);

    /**
     * @param userId the user whose cookie must be deleted
     */
    void clear(UUID userId);
}
