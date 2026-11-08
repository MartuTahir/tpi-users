package ar.edu.utn.frc.tup.p4.privacy.util;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.Locale;

/**
 * HMAC-SHA256 of a student number. Used so a retired number is never reused
 * and a number someone presents can be checked, without storing the number.
 */
public final class LegajoHasher {

    private LegajoHasher() {
    }

    /**
     * @param key    secret key bytes
     * @param legajo the student number
     * @return lowercase hex HMAC of the trimmed, upper-cased number
     */
    public static String hash(byte[] key, String legajo) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            String normalized = legajo.trim().toUpperCase(Locale.ROOT);
            return HexFormat.of().formatHex(
                    mac.doFinal(normalized.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is always available", e);
        }
    }
}
