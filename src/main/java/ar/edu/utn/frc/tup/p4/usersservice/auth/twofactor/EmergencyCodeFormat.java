package ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor;

import java.util.Locale;
import java.util.regex.Pattern;

/** Shared emergency syntax, isolated from ordinary factors. */
public final class EmergencyCodeFormat {

    /** Display namespace, distinct from TOTP and ordinary recovery codes. */
    public static final String PREFIX = "EM-";
    /** Case-insensitive syntax after request separator removal. */
    public static final String REGEX = "(?i:EM[23456789ABCDEFGHJKMNPQRSTUVWXYZ]{20})";
    /** Precompiled routing syntax. */
    private static final Pattern FORMAT = Pattern.compile(REGEX);
    /** Pasted separators; no other punctuation is accepted. */
    private static final Pattern SEPARATORS = Pattern.compile("[\\s-]");

    private EmergencyCodeFormat() {
        // Static syntax only; no credential material or state.
    }

    /**
     * Recognizes emergency input without requiring a credential service.
     * @param code raw or DTO-normalized factor
     * @return false for null, ordinary factors or malformed emergency input
     */
    public static boolean accepts(String code) {
        return code != null && FORMAT.matcher(normalise(code)).matches();
    }

    /**
     * Canonicalizes emergency material for routing and digesting.
     * @param code non-null credential
     * @return uppercase symbols without pasted separators
     */
    public static String normalise(String code) {
        return SEPARATORS.matcher(code).replaceAll("").toUpperCase(Locale.ROOT);
    }
}
