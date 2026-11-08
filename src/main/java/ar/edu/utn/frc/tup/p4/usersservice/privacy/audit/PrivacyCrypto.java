package ar.edu.utn.frc.tup.p4.usersservice.privacy.audit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * AES-GCM encryption of justifications, rectification values and contacts
 * (category C). The key is PRIVACY_SEAL_KEY (base64, 32 bytes); there is no
 * default, and using it without a key fails loudly.
 */
@Component
public class PrivacyCrypto {

    /** Current key version, stored with every ciphertext for rotation. */
    public static final int KEY_VERSION = 1;


    /** GCM nonce length in bytes. */
    private static final int NONCE_BYTES = 12;

    /** GCM tag length in bits. */
    private static final int TAG_BITS = 128;

    /** Source of nonces. */
    private final SecureRandom random = new SecureRandom();

    /** Base64 key as configured. */
    private final String configuredKey;

    /**
     * Encrypted value with its nonce.
     * @param ciphertext encrypted bytes with the GCM tag
     * @param nonce      the random nonce
     */
    public record Sealed(byte[] ciphertext, byte[] nonce) { }

    /** @param key PRIVACY_SEAL_KEY, base64 of 32 bytes (blank when unset) */
    public PrivacyCrypto(@Value("${users.privacy.seal-key:}") String key) {
        this.configuredKey = key;
    }

    /**
     * @param plain text to encrypt
     * @return the ciphertext and its nonce
     */
    public Sealed seal(String plain) {
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            random.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, nonce));
            return new Sealed(cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8)), nonce);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot encrypt a privacy value", e);
        }
    }

    /**
     * @param ciphertext encrypted bytes
     * @param nonce      the nonce used to encrypt
     * @return the decrypted text
     */
    public String open(byte[] ciphertext, byte[] nonce) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, nonce));
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot decrypt a privacy value", e);
        }
    }

    /**
     * @param plain text
     * @return lowercase hex SHA-256 of the text
     */
    public String hash(String plain) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(plain.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    private SecretKeySpec key() {
        if (configuredKey == null || configuredKey.isBlank()) {
            throw new IllegalStateException("PRIVACY_SEAL_KEY is not configured");
        }
        return new SecretKeySpec(Base64.getDecoder().decode(configuredKey), "AES");
    }
}
