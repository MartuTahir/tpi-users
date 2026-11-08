package ar.edu.utn.frc.tup.p4.privacy.util;

import java.util.Locale;

/** Display values of an anonymized account. */
public final class Anonymizer {

    /** Label prefix shown to other users. */
    private static final String LABEL = "Usuario anonimizado #";

    /** Number of id characters kept in the label. */
    private static final int SUFFIX = 6;

    private Anonymizer() {
    }

    /**
     * @param userId the person id
     * @return "Usuario anonimizado #xxxxxx"
     */
    public static String label(String userId) {
        String compact = userId.replace("-", "").toLowerCase(Locale.ROOT);
        return LABEL + compact.substring(0, Math.min(SUFFIX, compact.length()));
    }

    /**
     * @param userId the person id
     * @return an address that can never be delivered or collide with a real one
     */
    public static String erasedEmail(String userId) {
        return "erased+" + userId + "@invalid";
    }
}
