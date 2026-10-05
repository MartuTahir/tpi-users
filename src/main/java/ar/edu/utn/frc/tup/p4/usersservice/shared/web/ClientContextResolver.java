package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.InetAddress;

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
        return new ClientContext(ip, request.getHeader("User-Agent"));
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
