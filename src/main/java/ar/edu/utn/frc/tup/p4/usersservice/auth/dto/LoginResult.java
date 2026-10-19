package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

/**
 * DEC-56: what phase one of the login produced. Normally a second-factor challenge; when the
 * browser presented a valid trusted-device cookie, an already issued session.
 */
@SuppressWarnings("PMD.CommentSize")
public sealed interface LoginResult {

    /**
     * The second factor is asked.
     *
     * @param response the challenge, as the client receives it
     */
    record Challenge(LoginResponse response) implements LoginResult {
    }

    /**
     * The second factor was skipped by a trusted device.
     *
     * @param tokens the issued session, to be written as cookies
     */
    record Session(TokenResponse tokens) implements LoginResult {
    }
}
