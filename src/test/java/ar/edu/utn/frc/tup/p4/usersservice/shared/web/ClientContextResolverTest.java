package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

/** HU #4068 - whose address is recorded, and when the forwarding headers are believed. */
class ClientContextResolverTest {

    /** The gateway's default: the docker networks and the local host. */
    private static final String PROXIES = "172.16.0.0/12,127.0.0.1/32,::1/128";

    ClientContextResolver resolver = new ClientContextResolver(PROXIES);

    private MockHttpServletRequest request(String peer, String realIp, String forwardedFor) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(peer);
        if (realIp != null) {
            request.addHeader("X-Real-IP", realIp);
        }
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
        }
        return request;
    }

    @Test
    void behind_a_trusted_proxy_x_real_ip_is_the_client() {
        var client = resolver.resolve(request("172.18.0.5", "203.0.113.7", null));

        assertThat(client.ipAddress()).isEqualTo("203.0.113.7");
    }

    @Test
    void x_real_ip_wins_over_a_forwarded_for_the_client_may_have_prepended() {
        var client = resolver.resolve(request("172.18.0.5", "203.0.113.7", "6.6.6.6, 203.0.113.7"));

        assertThat(client.ipAddress()).isEqualTo("203.0.113.7");
    }

    @Test
    void without_x_real_ip_forwarded_for_is_read_from_the_right_skipping_proxies() {
        // The leftmost value, 6.6.6.6, is whatever the client chose to send.
        var client = resolver.resolve(request("172.18.0.5", null, "6.6.6.6, 203.0.113.7, 172.18.0.4"));

        assertThat(client.ipAddress()).isEqualTo("203.0.113.7");
    }

    @Test
    void a_broken_entry_in_the_chain_is_not_trusted_and_the_peer_is_recorded() {
        var client = resolver.resolve(request("172.18.0.5", null, "203.0.113.7, not-an-ip, 172.18.0.4"));

        assertThat(client.ipAddress()).isEqualTo("172.18.0.5");
    }

    @Test
    void a_peer_that_is_not_a_trusted_proxy_cannot_choose_its_address() {
        // Reaching the service directly: every header is forged, so none is believed.
        var client = resolver.resolve(request("198.51.100.20", "6.6.6.6", "7.7.7.7, 8.8.8.8"));

        assertThat(client.ipAddress()).isEqualTo("198.51.100.20");
    }

    @Test
    void a_trusted_proxy_with_no_forwarding_headers_is_recorded_as_itself() {
        var client = resolver.resolve(request("172.18.0.5", null, null));

        assertThat(client.ipAddress()).isEqualTo("172.18.0.5");
    }

    @Test
    void an_x_real_ip_that_is_not_an_ip_is_ignored() {
        for (String forged : new String[] {"999.999.999.999", "deadbeef", "::::", "1.2.3.4:8080",
                "<script>alert(1)</script>"}) {
            var client = resolver.resolve(request("172.18.0.5", forged, null));

            assertThat(client.ipAddress()).as(forged).isEqualTo("172.18.0.5");
        }
    }

    @Test
    void an_ipv6_client_is_recorded_in_canonical_form() {
        var client = resolver.resolve(request("172.18.0.5", "2001:db8::1", null));

        assertThat(client.ipAddress()).isEqualTo("2001:db8:0:0:0:0:0:1");
    }

    @Test
    void with_no_trusted_proxies_configured_headers_are_never_believed() {
        var strict = new ClientContextResolver("");

        var client = strict.resolve(request("172.18.0.5", "203.0.113.7", "203.0.113.7"));

        assertThat(client.ipAddress()).isEqualTo("172.18.0.5");
    }

    @Test
    void the_user_agent_is_passed_through() {
        MockHttpServletRequest request = request("172.18.0.5", "203.0.113.7", null);
        request.addHeader("User-Agent", "Firefox/130.0");

        assertThat(resolver.resolve(request).userAgent()).isEqualTo("Firefox/130.0");
    }
}
