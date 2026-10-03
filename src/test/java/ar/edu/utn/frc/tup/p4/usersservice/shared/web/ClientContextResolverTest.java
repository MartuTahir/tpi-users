package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

/** HU #4068 - which header the client IP is read from, and what is refused. */
class ClientContextResolverTest {

    ClientContextResolver resolver = new ClientContextResolver();

    private MockHttpServletRequest request(String realIp, String forwardedFor) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("172.18.0.5");   // the proxy, as the service sees it
        if (realIp != null) {
            request.addHeader("X-Real-IP", realIp);
        }
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
        }
        return request;
    }

    @Test
    void x_real_ip_wins_over_a_forwarded_for_the_client_may_have_prepended() {
        var client = resolver.resolve(request("203.0.113.7", "6.6.6.6, 203.0.113.7"));

        assertThat(client.ipAddress()).isEqualTo("203.0.113.7");
    }

    @Test
    void forwarded_for_uses_its_first_entry_when_there_is_no_real_ip() {
        var client = resolver.resolve(request(null, "203.0.113.7, 172.18.0.5"));

        assertThat(client.ipAddress()).isEqualTo("203.0.113.7");
    }

    @Test
    void the_peer_address_is_the_last_resort() {
        var client = resolver.resolve(request(null, null));

        assertThat(client.ipAddress()).isEqualTo("172.18.0.5");
    }

    @Test
    void ipv6_is_accepted() {
        var client = resolver.resolve(request("2001:db8::1", null));

        assertThat(client.ipAddress()).isEqualTo("2001:db8::1");
    }

    @Test
    void a_header_that_is_not_an_ip_is_dropped_not_stored() {
        var client = resolver.resolve(request("<script>alert(1)</script>", "not an ip"));

        assertThat(client.ipAddress()).isEqualTo("172.18.0.5");
    }

    @Test
    void the_user_agent_is_passed_through() {
        MockHttpServletRequest request = request("203.0.113.7", null);
        request.addHeader("User-Agent", "Firefox/130.0");

        assertThat(resolver.resolve(request).userAgent()).isEqualTo("Firefox/130.0");
    }
}
