package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.Base64;

/**
 * Verifies a password in the same time whether or not the account exists.
 *
 * <p>Without this, an unknown e-mail returns ~1 ms and a registered one ~100 ms
 * (BCrypt at cost 12, DEC-38), turning {@code POST /auth/login} into an
 * enumeration oracle. The fix is to spend the BCrypt against a decoy hash.
 */
// Non-negotiable 5: the two checks answered the same, but took ~1 ms and
// ~100 ms - the timing was the oracle. The decoy hash is seeded from random
// bytes at startup instead of hardcoded: if DEC-38's cost is raised later, a
// constant would silently stop costing the same as the real comparison.
@Component
// Javadoc kept whole: it carries either one @param per dependency or the
// decision behind the endpoint, and six lines do not fit it.
@SuppressWarnings("PMD.CommentSize")
public class UniformCostPasswordVerifier {

    /** Size of the random noise used to seed the decoy hash (bytes). */
    private static final int DECOY_NOISE_BYTES = 32;

    /** Encoder reused for both the decoy and the real comparison. */
    private final PasswordEncoder encoder;
    /** BCrypt hash of a never-revealed plaintext; forces uniform cost. */
    private final String decoyHash;

    /**
     * Builds the verifier and seeds the decoy hash from random bytes.
     *
     * @param incomingEncoder the password encoder used for both the decoy and
     *                        real comparisons.
     */
    public UniformCostPasswordVerifier(PasswordEncoder incomingEncoder) {
        this.encoder = incomingEncoder;
        byte[] noise = new byte[DECOY_NOISE_BYTES];
        new SecureRandom().nextBytes(noise);
        // The plaintext is discarded here and nobody — this process included —
        // ever holds it, so no input can match this hash.
        this.decoyHash = encoder.encode(Base64.getEncoder().encodeToString(noise));
    }

    /**
     * Compares a candidate password against the stored hash, or against the
     * decoy hash when no account exists, to keep the response time uniform.
     *
     * @param rawPassword the plaintext password typed by the user (may be null).
     * @param storedHash  the account's hash, or {@code null} when there is no
     *                    account. {@code null} spends the same BCrypt against
     *                    the decoy and then returns false.
     * @return {@code true} when the password matches the stored hash,
     *         {@code false} otherwise (including when there is no account).
     */
    public boolean matches(String rawPassword, String storedHash) {
        String candidate = rawPassword == null ? "" : rawPassword;
        if (storedHash == null) {
            encoder.matches(candidate, decoyHash);
            return false;
        }
        return encoder.matches(candidate, storedHash);
    }
}
