package ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor;

import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Locale;
import java.util.OptionalLong;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Time-based one-time passwords, RFC 6238 over RFC 4226: HMAC-SHA1, six
 * digits and a 30 second step. Authenticator apps ignore other values, so none
 * of them is configurable. Pure functions: the clock arrives as an argument.
 */
// Javadoc kept whole: one @param per argument does not fit six lines.
@SuppressWarnings("PMD.CommentSize")
public final class TotpGenerator {

    /** Seconds each code stays the current one. */
    public static final int PERIOD_SECONDS = 30;

    /** Digits of a code. */
    public static final int DIGITS = 6;

    /** What a code looks like, as a regular expression for the request validation. */
    public static final String CODE_REGEX = "\\d{" + DIGITS + "}";

    /** The same shape, compiled once. */
    private static final Pattern CODE_PATTERN = Pattern.compile(CODE_REGEX);

    /** Bytes of a freshly generated secret (160 bits, as RFC 4226 advises). */
    private static final int SECRET_BYTES = 20;

    /** Modulus that keeps the last {@link #DIGITS} digits. */
    private static final int MODULUS = 1_000_000;

    /** Mask for the low nibble that picks the dynamic truncation offset. */
    private static final int OFFSET_MASK = 0x0F;

    /** Bytes the dynamic truncation reads. */
    private static final int TRUNCATED_BYTES = 4;

    /** Mask that drops the sign bit of the truncated integer. */
    private static final int SIGN_MASK = 0x7FFFFFFF;

    /** Bits that one Base32 character carries. */
    private static final int BASE32_BITS = 5;

    /** Mask for the bits of one Base32 character. */
    private static final int BASE32_MASK = 0x1F;

    /** Bits in a byte. */
    private static final int BYTE_BITS = 8;

    /** The RFC 4648 Base32 alphabet. */
    private static final String BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    /** Source of the secret bytes. */
    private static final SecureRandom RANDOM = new SecureRandom();

    /**
     * Whether a value is exactly the digits of a code, with nothing around them.
     *
     * @param value what the user typed, already tidied
     * @return {@code true} for {@value #DIGITS} digits
     */
    public static boolean isSixDigits(String value) {
        return value != null && CODE_PATTERN.matcher(value).matches();
    }

    private TotpGenerator() {
        // Static functions only.
    }

    /**
     * Generates a secret for a new enrolment.
     *
     * @return {@value #SECRET_BYTES} random bytes
     */
    public static byte[] generateSecret() {
        byte[] secret = new byte[SECRET_BYTES];
        RANDOM.nextBytes(secret);
        return secret;
    }

    /**
     * Encodes bytes as RFC 4648 Base32, uppercase and without padding, which is
     * what the {@code secret} parameter of an {@code otpauth://} URI expects.
     *
     * @param data the bytes to encode
     * @return the Base32 text
     */
    public static String base32(byte[] data) {
        StringBuilder out = new StringBuilder((data.length * BYTE_BITS + BASE32_BITS - 1) / BASE32_BITS);
        int buffer = 0;
        int bits = 0;
        for (byte b : data) {
            buffer = (buffer << BYTE_BITS) | Byte.toUnsignedInt(b);
            bits += BYTE_BITS;
            while (bits >= BASE32_BITS) {
                out.append(BASE32_ALPHABET.charAt((buffer >> (bits - BASE32_BITS)) & BASE32_MASK));
                bits -= BASE32_BITS;
            }
        }
        if (bits > 0) {
            out.append(BASE32_ALPHABET.charAt((buffer << (BASE32_BITS - bits)) & BASE32_MASK));
        }
        return out.toString();
    }

    /**
     * Returns the number of the 30 s step that contains an instant.
     *
     * @param instant the moment to place
     * @return seconds since the epoch divided by the period
     */
    public static long step(Instant instant) {
        return Math.floorDiv(instant.getEpochSecond(), PERIOD_SECONDS);
    }

    /**
     * Computes the code of one step.
     *
     * @param secret the shared secret
     * @param step the step number
     * @return the code, zero-padded to {@value #DIGITS} digits
     */
    public static String code(byte[] secret, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(Long.BYTES).putLong(step).array());
            int offset = hash[hash.length - 1] & OFFSET_MASK;
            int truncated = ByteBuffer.wrap(hash, offset, TRUNCATED_BYTES).getInt() & SIGN_MASK;
            // Locale.ROOT: the default locale may print the digits in another script.
            return String.format(Locale.ROOT, "%0" + DIGITS + "d", truncated % MODULUS);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA1 is not available", e);
        }
    }

    /**
     * Finds the step a code belongs to, within the window around now. Every
     * step is compared in constant time.
     *
     * @param secret the shared secret
     * @param candidate what the user typed
     * @param now the moment to check against
     * @param windowSteps steps accepted before and after the current one
     * @return the matching step, or empty when none matches
     */
    public static OptionalLong match(byte[] secret, String candidate, Instant now, int windowSteps) {
        if (candidate == null || candidate.length() != DIGITS) {
            return OptionalLong.empty();
        }
        byte[] given = candidate.getBytes(StandardCharsets.UTF_8);
        long current = step(now);
        long matched = -1;
        for (long s = Math.max(0, current - windowSteps); s <= current + windowSteps; s++) {
            byte[] expected = code(secret, s).getBytes(StandardCharsets.UTF_8);
            if (MessageDigest.isEqual(expected, given)) {
                matched = s;
            }
        }
        return matched < 0 ? OptionalLong.empty() : OptionalLong.of(matched);
    }

    /**
     * Builds the {@code otpauth://} URI an authenticator app reads from a QR.
     *
     * @param issuer the name shown for the account
     * @param account the account label, usually the email
     * @param secretBase32 the secret, Base32 encoded
     * @return the URI
     */
    public static String otpauthUri(String issuer, String account, String secretBase32) {
        String encodedIssuer = encode(issuer);
        return "otpauth://totp/" + encodedIssuer + ":" + encode(account)
                + "?secret=" + secretBase32
                + "&issuer=" + encodedIssuer
                + "&algorithm=SHA1&digits=" + DIGITS
                + "&period=" + PERIOD_SECONDS;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
