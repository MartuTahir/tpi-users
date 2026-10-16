package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Reads the client IP and user agent of a request.
 *
 * <p>Anyone can send {@code X-Real-IP} or {@code X-Forwarded-For}, so they are
 * trusted by WHO sent the request, not by name: only when the TCP peer is in the
 * configured trusted-proxy ranges (the same idea as the gateway's
 * {@code trusted-proxies}). Any other peer gets its own address recorded and its
 * headers ignored. Behind a trusted proxy, nginx SETS {@code X-Real-IP} (a client
 * cannot overwrite it), so it wins; otherwise {@code X-Forwarded-For} is read
 * from the right, skipping trusted proxies, because the left end is whatever the
 * client chose to send.
 */
// The class and resolve() comments explain the trust rules; they exceed
// PMD's CommentSize cap on purpose.
@SuppressWarnings("PMD.CommentSize")
@Component
public class ClientContextResolver {

    /** Name of the cookie that identifies a browser across logins. */
    public static final String DEVICE_COOKIE = "fu_did";

    /** A device id is a UUID; anything else in the cookie is ignored. */
    private static final Pattern DEVICE_ID_PATTERN =
            Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    /** Proxies whose forwarding headers are believed. */
    private final TrustedProxies trusted;

    /**
     * @param trustedProxies comma-separated ranges, e.g. {@code 172.16.0.0/12,127.0.0.1/32}
     */
    public ClientContextResolver(
            @Value("${app.client-ip.trusted-proxies:172.16.0.0/12,127.0.0.1/32,::1/128}") String trustedProxies) {
        this.trusted = TrustedProxies.parse(trustedProxies);
    }

    /**
     * @param request the incoming request
     * @return the client IP and user agent, each possibly {@code null}
     */
    public ClientContext resolve(HttpServletRequest request) {
        InetAddress peer = IpLiteral.parse(request.getRemoteAddr());
        InetAddress client = peer;
        if (peer != null && trusted.contains(peer)) {
            InetAddress forwarded = forwardedClient(request);
            if (forwarded != null) {
                client = forwarded;
            }
        }
        String ip = client == null ? null : IpLiteral.canonical(client);
        String device = deviceCookie(request);
        boolean issued = device == null;
        return new ClientContext(ip, request.getHeader("User-Agent"),
                issued ? UUID.randomUUID().toString() : device, issued);
    }

    /**
     * The device id the browser sent, if it is one this service could have issued. Anything
     * else (an empty value, a forged string) counts as no cookie, so a new id replaces it.
     *
     * @param request the incoming request
     * @return the device id in lower case, or {@code null} when the request carries none
     */
    private String deviceCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (DEVICE_COOKIE.equals(cookie.getName()) && cookie.getValue() != null
                    && DEVICE_ID_PATTERN.matcher(cookie.getValue()).matches()) {
                return cookie.getValue().toLowerCase(Locale.ROOT);
            }
        }
        return null;
    }

    private InetAddress forwardedClient(HttpServletRequest request) {
        InetAddress real = IpLiteral.parse(request.getHeader("X-Real-IP"));
        if (real != null) {
            return real;
        }
        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (forwardedFor == null) {
            return null;
        }
        String[] hops = forwardedFor.split(",");
        for (int index = hops.length - 1; index >= 0; index--) {
            InetAddress hop = IpLiteral.parse(hops[index]);
            if (hop == null) {
                // A broken entry means the chain cannot be trusted any further left.
                return null;
            }
            if (!trusted.contains(hop)) {
                return hop;
            }
        }
        return null;
    }
}
