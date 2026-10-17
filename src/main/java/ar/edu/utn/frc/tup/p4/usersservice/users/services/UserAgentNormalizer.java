package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import java.util.List;
import java.util.Locale;

/**
 * Normalizes raw {@code User-Agent} headers into coarse browser and operating
 * system families so minor version upgrades do not trigger false new-device
 * alerts (HU #4076).
 */
public final class UserAgentNormalizer {

    /** Fallback family when the header is missing or blank. */
    public static final String UNKNOWN = "Unknown";

    /** Fallback family when the header does not match a known family. */
    public static final String OTHER = "Other";

    /** Ordered browser detection rules; specific engines precede generic ones. */
    private static final List<FamilyRule> BROWSER_RULES = List.of(
            new FamilyRule("Edge", List.of("edg/", "edgios/", "edga/", "edge")),
            new FamilyRule("Opera", List.of("opr/", "opera")),
            new FamilyRule("Firefox", List.of("firefox/", "fxios/")),
            new FamilyRule("Chrome", List.of("chrome/", "crios/")),
            new FamilyRule("Safari", List.of("safari/")));

    /** Ordered OS detection rules; iOS precedes Mac OS X and Android precedes Linux. */
    private static final List<FamilyRule> OS_RULES = List.of(
            new FamilyRule("Windows", List.of("windows")),
            new FamilyRule("iOS", List.of("iphone", "ipad", "ipod")),
            new FamilyRule("Mac OS X", List.of("mac os x", "macintosh")),
            new FamilyRule("Android", List.of("android")),
            new FamilyRule("Linux", List.of("linux")));

    private UserAgentNormalizer() {
        // Utility class.
    }

    /**
     * Extracts the browser family from a {@code User-Agent} header.
     *
     * @param userAgent raw {@code User-Agent} header, or {@code null}
     * @return the normalized browser family
     */
    public static String getBrowserFamily(String userAgent) {
        return match(userAgent, BROWSER_RULES);
    }

    /**
     * Extracts the operating system family from a {@code User-Agent} header.
     *
     * @param userAgent raw {@code User-Agent} header, or {@code null}
     * @return the normalized operating system family
     */
    public static String getOsFamily(String userAgent) {
        return match(userAgent, OS_RULES);
    }

    private static String match(String userAgent, List<FamilyRule> rules) {
        if (userAgent == null || userAgent.isBlank()) {
            return UNKNOWN;
        }
        String lower = userAgent.toLowerCase(Locale.ROOT);
        for (FamilyRule rule : rules) {
            if (rule.matches(lower)) {
                return rule.family();
            }
        }
        return OTHER;
    }

    private record FamilyRule(String family, List<String> tokens) {

        boolean matches(String lowerUserAgent) {
            for (String token : tokens) {
                if (lowerUserAgent.contains(token)) {
                    return true;
                }
            }
            return false;
        }
    }
}
