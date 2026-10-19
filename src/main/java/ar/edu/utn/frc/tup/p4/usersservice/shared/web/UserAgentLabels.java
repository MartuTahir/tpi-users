package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import java.util.Locale;

/**
 * DEC-56: turns a raw {@code User-Agent} into the short labels a person recognises
 * ("Windows", "Chrome"). One parser for the trusted devices: the label stored when a device
 * is trusted and the operating system compared on every later use come from here, so they
 * can never disagree. The raw header is never stored.
 *
 * @param device the family of the machine, e.g. {@code Windows} or {@code Android}
 * @param browser the browser, e.g. {@code Chrome}
 * @param osFamily the operating-system family compared when a trusted device comes back
 */
@SuppressWarnings("PMD.CommentSize")
public record UserAgentLabels(String device, String browser, String osFamily) {

    /** Label for anything the parser does not recognise. */
    public static final String UNKNOWN = "Unknown";

    /**
     * @param userAgent the raw header, possibly {@code null}
     * @return the labels; every one is {@link #UNKNOWN} when the header says nothing useful
     */
    public static UserAgentLabels parse(String userAgent) {
        String ua = userAgent == null ? "" : userAgent.toLowerCase(Locale.ROOT);
        String os = os(ua);
        return new UserAgentLabels(os, browser(ua), os);
    }

    private static String os(String ua) {
        if (ua.contains("android")) {
            return "Android";
        }
        if (ua.contains("iphone") || ua.contains("ipad")) {
            return "iOS";
        }
        if (ua.contains("windows")) {
            return "Windows";
        }
        if (ua.contains("mac os") || ua.contains("macintosh")) {
            return "macOS";
        }
        if (ua.contains("cros")) {
            return "ChromeOS";
        }
        if (ua.contains("linux")) {
            return "Linux";
        }
        return UNKNOWN;
    }

    private static String browser(String ua) {
        if (ua.contains("edg/")) {
            return "Edge";
        }
        if (ua.contains("firefox/") || ua.contains("fxios/")) {
            return "Firefox";
        }
        if (ua.contains("chrome/") || ua.contains("crios/")) {
            return "Chrome";
        }
        if (ua.contains("safari/")) {
            return "Safari";
        }
        return UNKNOWN;
    }
}
