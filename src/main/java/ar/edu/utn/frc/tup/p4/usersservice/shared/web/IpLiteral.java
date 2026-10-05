package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.regex.Pattern;

/**
 * Parses text that must be an IP address, and nothing else. Header values and
 * connection data end up in a table and, later, on a screen, so anything that
 * is not a real IPv4 or IPv6 literal is refused rather than stored.
 *
 * <p>It never resolves a host name: {@link InetAddress#getByName} is only
 * called on text already proven to be a numeric literal, so no DNS query can
 * happen.
 */
// The class comment explains why only literals are parsed; it exceeds
// PMD's CommentSize cap on purpose.
@SuppressWarnings("PMD.CommentSize")
public final class IpLiteral {

    /** Longest textual IP: an IPv6 address with an embedded IPv4 tail. */
    private static final int MAX_LENGTH = 45;

    /** One IPv4 octet, 0 to 255, with no leading zeros (they read as octal elsewhere). */
    private static final String OCTET = "(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)";

    /** Four octets. */
    private static final Pattern IPV4 = Pattern.compile("(?:" + OCTET + "\\.){3}" + OCTET);

    /** Characters an IPv6 literal may contain: hex digits, colons and a dotted tail. */
    private static final Pattern IPV6_CHARS = Pattern.compile("[0-9A-Fa-f:.]+");

    /** An IPv6 address has at least two colons; fewer is a host:port or a typo. */
    private static final int MIN_IPV6_COLONS = 2;

    private IpLiteral() {
        // Static helpers only.
    }

    /**
     * @param text the candidate address, possibly {@code null} and possibly padded
     * @return the address, or {@code null} when the text is not an IPv4 or IPv6 literal
     */
    public static InetAddress parse(String text) {
        if (text == null) {
            return null;
        }
        String candidate = text.trim();
        if (candidate.isEmpty() || candidate.length() > MAX_LENGTH) {
            return null;
        }
        boolean numeric = IPV4.matcher(candidate).matches() || looksLikeIpv6(candidate);
        if (!numeric) {
            return null;
        }
        try {
            return InetAddress.getByName(candidate);
        } catch (UnknownHostException invalid) {
            return null;
        }
    }

    /**
     * @param address a parsed address
     * @return its canonical text: dotted for IPv4, full colon-separated for IPv6
     */
    public static String canonical(InetAddress address) {
        return address.getHostAddress();
    }

    private static boolean looksLikeIpv6(String candidate) {
        return IPV6_CHARS.matcher(candidate).matches()
                && candidate.chars().filter(character -> character == ':').count() >= MIN_IPV6_COLONS;
    }
}
