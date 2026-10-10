package ar.edu.utn.frc.tup.p4.usersservice.shared.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

/**
 * SHA-256 written as Base64url, the way this service stores every single-use
 * secret in Redis. The secret is already at least 256 random bits, so a plain
 * digest is enough: there is no dictionary to build. Keeping the one
 * implementation here stops the activation link, the reset link and the
 * invitation token from drifting apart.
 */
public final class TokenHashing {

    private TokenHashing() { }

    /**
     * @param token the plaintext secret
     * @return the Base64url SHA-256 of the secret
     */
    public static String sha256Base64Url(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 must be available", exception);
        }
    }
}
