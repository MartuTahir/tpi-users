package ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor;

import ar.edu.utn.frc.tup.p4.usersservice.config.TotpProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * The keys derived from {@code users.totp.encryption-key}. Building it checks
 * the key, so a missing, malformed or short key stops the application at
 * start, the same posture as the RS256 keys. No message names the value.
 */
@Component
public final class TotpKeyMaterial {

    /** Bytes of the master key: AES-256. */
    private static final int KEY_BYTES = 32;

    /** Label that separates the recovery-code key from the encryption key. */
    private static final String RECOVERY_CONTEXT = "recovery-code-v1";

    /** Key that encrypts the stored secrets. */
    private final SecretKey aesKey;

    /** Key that signs the stored recovery-code hashes. */
    private final SecretKey hmacKey;

    /**
     * Reads and validates the master key and derives both working keys.
     *
     * @param properties the TOTP settings
     */
    public TotpKeyMaterial(TotpProperties properties) {
        byte[] master = decode(properties.encryptionKey());
        try {
            this.aesKey = new SecretKeySpec(master, "AES");
            this.hmacKey = new SecretKeySpec(hmac(master, RECOVERY_CONTEXT), "HmacSHA256");
        } finally {
            Arrays.fill(master, (byte) 0);
        }
    }

    /**
     * Returns the key that encrypts the stored secrets.
     *
     * @return the AES key
     */
    public SecretKey encryptionKey() {
        return aesKey;
    }

    /**
     * Returns the key that signs the stored recovery-code hashes.
     *
     * @return the HMAC key
     */
    public SecretKey recoveryKey() {
        return hmacKey;
    }

    // The decoder's own message quotes the offending character of the key, so
    // the cause is dropped on purpose.
    @SuppressWarnings("PMD.PreserveStackTrace")
    private static byte[] decode(String base64) {
        if (base64 == null || base64.isBlank()) {
            throw new IllegalStateException(
                    "users.totp.encryption-key is required: base64 of " + KEY_BYTES + " random bytes");
        }
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(base64.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("users.totp.encryption-key is not valid base64");
        }
        if (raw.length != KEY_BYTES) {
            Arrays.fill(raw, (byte) 0);
            throw new IllegalStateException(
                    "users.totp.encryption-key must be exactly " + KEY_BYTES + " bytes once decoded");
        }
        return raw;
    }

    private static byte[] hmac(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is not available", e);
        }
    }
}
