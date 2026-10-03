package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

/**
 * Reads the client IP and user agent of a request. Behind nginx the TCP peer
 * is always a proxy. nginx SETS X-Real-IP (a client cannot forge it) but
 * APPENDS to X-Forwarded-For (a client can prepend), so X-Real-IP wins.
 */
@SuppressWarnings("PMD.AtLeastOneConstructor")
@Component
public class ClientContextResolver {

    /** Longest textual IP: an IPv6 address with an embedded IPv4 tail. */
    private static final int MAX_IP_LENGTH = 45;

    /** Hex digits, dots and colons: enough for IPv4 and IPv6, nothing else. */
    private static final Pattern IP_CHARS = Pattern.compile("[0-9A-Fa-f:.]{2," + MAX_IP_LENGTH + "}");

    /**
     * @param request the incoming request
     * @return the client IP and user agent, each possibly {@code null}
     */
    public ClientContext resolve(HttpServletRequest request) {
        String ip = validIp(request.getHeader("X-Real-IP"));
        if (ip == null) {
            ip = validIp(firstOf(request.getHeader("X-Forwarded-For")));
        }
        if (ip == null) {
            ip = validIp(request.getRemoteAddr());
        }
        return new ClientContext(ip, request.getHeader("User-Agent"));
    }

    private static String firstOf(String forwardedFor) {
        if (forwardedFor == null) {
            return null;
        }
        int comma = forwardedFor.indexOf(',');
        return comma < 0 ? forwardedFor : forwardedFor.substring(0, comma);
    }

    /**
     * A header is client-influenced text that ends up in a table and, later, in
     * a screen: anything that is not an IP literal is dropped, not escaped.
     *
     * @param candidate the raw header value, possibly {@code null}
     * @return the trimmed IP literal, or {@code null} when it is not one
     */
    private static String validIp(String candidate) {
        if (candidate == null) {
            return null;
        }
        String trimmed = candidate.trim();
        return IP_CHARS.matcher(trimmed).matches() ? trimmed : null;
    }
}
