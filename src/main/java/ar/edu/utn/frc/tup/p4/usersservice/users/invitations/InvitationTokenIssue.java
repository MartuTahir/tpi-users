package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import java.time.Duration;

/**
 * Outcome of asking for the invitation token of one roster entry.
 *
 * @param state  the token data: freshly issued or the live one that was kept
 * @param secret the plaintext token, or {@code null} when a live one was kept
 * @param ttl    effective TTL of a freshly issued token, or {@code null} when
 *               a live one was kept
 */
public record InvitationTokenIssue(InvitationTokenState state, String secret, Duration ttl) {

    /**
     * @return whether a new link must be mailed; a kept token is not re-sent
     */
    public boolean mailRequired() {
        return secret != null;
    }
}
