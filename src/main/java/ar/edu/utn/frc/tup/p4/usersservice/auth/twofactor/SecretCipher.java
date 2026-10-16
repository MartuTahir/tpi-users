package ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import org.springframework.stereotype.Component;

/**
 * Encrypts the TOTP secret at rest with AES-256-GCM. The server needs the
 * secret back to compute codes, so it is encrypted and not hashed. The user id
 * is bound in as associated data: a ciphertext copied to another user's row
 * fails to decrypt. A decryption failure is an internal error and never an
 * "invalid code".
 */
@Component
public final class SecretCipher {

    /** Version written next to every ciphertext, so a key can be rotated later. */
    public static final int CURRENT_KEY_VERSION = 1;

    /** Cipher transformation. */
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";

    /** Bytes of the random nonce GCM recommends. */
    private static final int NONCE_BYTES = 12;

    /** Bits of the authentication tag. */
    private static final int TAG_BITS = 128;

    /** Source of the nonces. */
    private final SecureRandom random = new SecureRandom();

    /** The keys derived from configuration. */
    private final TotpKeyMaterial keys;

    /**
     * Wires the cipher to its key.
     *
     * @param keyMaterial the validated keys
     */
    public SecretCipher(TotpKeyMaterial keyMaterial) {
        this.keys = keyMaterial;
    }

    /**
     * A ciphertext with what is needed to decrypt it again.
     *
     * @param ciphertext the encrypted bytes, authentication tag included
     * @param nonce the nonce used for this encryption
     * @param keyVersion the version of the key that encrypted it
     */
    public record Sealed(byte[] ciphertext, byte[] nonce, int keyVersion) { }

    /**
     * Encrypts a secret for one user, with a fresh nonce.
     *
     * @param userId the owner, bound in as associated data
     * @param plaintext the secret
     * @return the ciphertext, nonce and key version to store
     */
    public Sealed encrypt(UUID userId, byte[] plaintext) {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, keys.encryptionKey(), new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(aad(userId));
            return new Sealed(cipher.doFinal(plaintext), nonce, CURRENT_KEY_VERSION);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("The TOTP secret could not be encrypted", e);
        }
    }

    /**
     * Decrypts a stored secret.
     *
     * @param userId the owner the secret was encrypted for
     * @param sealed what {@link #encrypt} returned
     * @return the secret
     */
    public byte[] decrypt(UUID userId, Sealed sealed) {
        if (sealed.keyVersion() != CURRENT_KEY_VERSION) {
            throw new IllegalStateException("Unsupported TOTP key version " + sealed.keyVersion());
        }
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, keys.encryptionKey(), new GCMParameterSpec(TAG_BITS, sealed.nonce()));
            cipher.updateAAD(aad(userId));
            return cipher.doFinal(sealed.ciphertext());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("The TOTP secret could not be decrypted", e);
        }
    }

    private static byte[] aad(UUID userId) {
        return ByteBuffer.allocate(2 * Long.BYTES)
                .putLong(userId.getMostSignificantBits())
                .putLong(userId.getLeastSignificantBits())
                .array();
    }
}
