package ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import org.springframework.stereotype.Component;

/**
 * Makes, normalises and hashes recovery codes. A code is 10 characters from an
 * alphabet without look-alikes, shown as {@code XXXXX-XXXXX}. At about 49 bits
 * a plain hash could be brute-forced offline if the database leaked, so the
 * stored value is an HMAC keyed with a key that is not in the database.
 */
@Component
public final class RecoveryCodes {

    /** No 0, 1, I, L or O: they are read wrongly from a screen or a page. */
    private static final String ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";

    /** Characters in a code, hyphen not included. */
    private static final int LENGTH = 10;

    /** Characters before the hyphen. */
    private static final int GROUP = 5;

    /** What a typed code looks like once normalised. */
    private static final Pattern NORMALISED = Pattern.compile("[2-9A-HJKMNP-Z]{" + LENGTH + "}");

    /** What is dropped from a typed code: hyphens and any whitespace. */
    private static final Pattern SEPARATORS = Pattern.compile("[\\s-]");

    /** Source of the characters. */
    private final SecureRandom random = new SecureRandom();

    /** The keys derived from configuration. */
    private final TotpKeyMaterial keys;

    /**
     * Wires the hashing to its key.
     *
     * @param keyMaterial the validated keys
     */
    public RecoveryCodes(TotpKeyMaterial keyMaterial) {
        this.keys = keyMaterial;
    }

    /**
     * Makes a new code.
     *
     * @return the code as shown to the user, {@code XXXXX-XXXXX}
     */
    public String generate() {
        StringBuilder code = new StringBuilder(LENGTH + 1);
        for (int i = 0; i < LENGTH; i++) {
            if (i == GROUP) {
                code.append('-');
            }
            code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return code.toString();
    }

    /**
     * Whether a value is shaped like a recovery code, before it is looked up.
     *
     * @param input what the user typed
     * @return {@code true} when it has the right characters and length
     */
    public boolean looksLikeCode(String input) {
        return input != null && NORMALISED.matcher(normalise(input)).matches();
    }

    /**
     * Brings what the user typed to the stored form: trimmed, upper case, no
     * hyphen and no spaces.
     *
     * @param input what the user typed
     * @return the normalised text
     */
    public String normalise(String input) {
        return SEPARATORS.matcher(input).replaceAll("").toUpperCase(Locale.ROOT);
    }

    /**
     * Hashes a code for storage and lookup.
     *
     * @param input a code, normalised or not
     * @return the hex HMAC-SHA256 of the normalised code
     */
    public String hash(String input) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(keys.recoveryKey());
            return HexFormat.of().formatHex(mac.doFinal(normalise(input).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is not available", e);
        }
    }
}
