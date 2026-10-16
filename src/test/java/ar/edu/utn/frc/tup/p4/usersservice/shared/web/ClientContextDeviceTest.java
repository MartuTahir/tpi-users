package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import ar.edu.utn.frc.tup.p4.usersservice.auth.services.DeviceCookieService;
import ar.edu.utn.frc.tup.p4.usersservice.config.CookieProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.DeviceHistoryProperties;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** The device cookie: when a login keeps the browser's id and when it hands out a new one. */
class ClientContextDeviceTest {

    private static final String DEVICE = "0f8fad5b-d9cb-469f-a165-70867728950e";

    ClientContextResolver resolver = new ClientContextResolver("172.16.0.0/12,127.0.0.1/32,::1/128");
    DeviceCookieService cookies = new DeviceCookieService(new CookieProperties(true),
            new DeviceHistoryProperties(Duration.ofDays(730), Duration.ofDays(730), 50));

    private MockHttpServletRequest request(Cookie... sent) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("203.0.113.7");
        if (sent.length > 0) {
            request.setCookies(sent);
        }
        return request;
    }

    @Test
    void a_browser_that_sends_its_device_id_keeps_it() {
        ClientContext client = resolver.resolve(request(new Cookie("fu_did", DEVICE)));

        assertThat(client.deviceId()).isEqualTo(DEVICE);
        assertThat(client.deviceIssued()).isFalse();
    }

    @Test
    void a_browser_without_the_cookie_gets_a_new_random_id() {
        ClientContext first = resolver.resolve(request());
        ClientContext second = resolver.resolve(request());

        assertThat(first.deviceIssued()).isTrue();
        assertThat(first.deviceId()).matches("[0-9a-f-]{36}").isNotEqualTo(second.deviceId());
    }

    @Test
    void a_cookie_that_is_not_a_uuid_is_replaced() {
        ClientContext client = resolver.resolve(request(new Cookie("fu_did", "not-a-device")));

        assertThat(client.deviceIssued()).isTrue();
        assertThat(client.deviceId()).isNotEqualTo("not-a-device");
    }

    @Test
    void the_cookie_is_written_with_the_flags_the_spec_asks_for() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        cookies.write(response, new ClientContext("1.1.1.1", "ua", DEVICE, true));

        String header = response.getHeader(HttpHeaders.SET_COOKIE);
        assertThat(header).contains("fu_did=" + DEVICE)
                .contains("HttpOnly").contains("Secure").contains("SameSite=Strict")
                .contains("Path=/api/").contains("Max-Age=" + Duration.ofDays(730).toSeconds());
    }

    @Test
    void a_browser_that_already_has_the_cookie_gets_the_same_id_with_a_renewed_life() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        cookies.write(response, new ClientContext("1.1.1.1", "ua", DEVICE, false));

        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).contains("fu_did=" + DEVICE)
                .contains("Max-Age=" + Duration.ofDays(730).toSeconds());
    }

    @Test
    void a_caller_without_origin_is_given_no_cookie() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        cookies.write(response, ClientContext.NONE);
        cookies.write(response, null);

        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
    }
}
