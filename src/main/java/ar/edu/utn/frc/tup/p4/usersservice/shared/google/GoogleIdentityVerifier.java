package ar.edu.utn.frc.tup.p4.usersservice.shared.google;

/**
 * Checks a token that Google handed to the browser before the service believes
 * the {@code sub} or the address in it.
 */
@SuppressWarnings("PMD.CommentSize")
public interface GoogleIdentityVerifier {

    /** Longest ID token accepted. A real one is a few hundred bytes; anything longer is not one. */
    int MAX_CREDENTIAL_LENGTH = 8192;

    /**
     * Verifies the token.
     *
     * @param credential the ID token Google returned to the client
     * @return the identity it carries, with a verified, normalized address
     * @throws ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException
     *         {@code invalid-google-credential} when the token does not verify, or
     *         {@code google-unavailable} when Google sign-in is not configured
     */
    GoogleIdentity verify(String credential);
}
