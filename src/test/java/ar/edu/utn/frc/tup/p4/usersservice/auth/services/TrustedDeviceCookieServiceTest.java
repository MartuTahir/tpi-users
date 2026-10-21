package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.CookieProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.TrustedDeviceProperties;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** DEC-56: one cookie per user, with the attributes the browser needs to send and clear it. */
class TrustedDeviceCookieServiceTest {

    private final TrustedDeviceCookieService cookies = new TrustedDeviceCookieService(
            new CookieProperties(true), new TrustedDeviceProperties(Duration.ofDays(10), 5, 10,
            Duration.ofHours(48), Duration.ofSeconds(10), ""));

    @Test
    void the_name_is_per_user_and_never_the_user_id() {
        UUID ana = UUID.randomUUID();
        UUID beto = UUID.randomUUID();

        assertThat(TrustedDeviceCookieService.nameFor(ana)).matches("fu_td_[0-9a-f]{12}")
                .isEqualTo(TrustedDeviceCookieService.nameFor(ana))
                .isNotEqualTo(TrustedDeviceCookieService.nameFor(beto))
                .doesNotContain(ana.toString().substring(0, 8));
    }

    @Test
    void a_token_is_43_url_safe_characters_and_never_repeats() {
        String token = cookies.newToken();

        assertThat(TrustedDeviceCookieService.wellFormed(token)).isTrue();
        assertThat(token).hasSize(43);
        assertThat(cookies.newToken()).isNotEqualTo(token);
        assertThat(cookies.hash(token)).isNotEqualTo(token).hasSize(43);
    }

    @Test
    void anything_that_is_not_a_token_is_malformed() {
        assertThat(TrustedDeviceCookieService.wellFormed(null)).isFalse();
        assertThat(TrustedDeviceCookieService.wellFormed("")).isFalse();
        assertThat(TrustedDeviceCookieService.wellFormed("short")).isFalse();
        assertThat(TrustedDeviceCookieService.wellFormed("a".repeat(44))).isFalse();
        assertThat(TrustedDeviceCookieService.wellFormed("a".repeat(42) + "!")).isFalse();
    }

    @Test
    void it_is_written_http_only_strict_on_the_users_path_for_ten_days() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        UUID user = UUID.randomUUID();

        cookies.write(response, user, cookies.newToken());

        String header = response.getHeader("Set-Cookie");
        assertThat(header).startsWith(TrustedDeviceCookieService.nameFor(user) + "=")
                .contains("Path=/api/users/;").contains("HttpOnly").contains("SameSite=Strict")
                .contains("Secure").contains("Max-Age=864000").doesNotContain("Domain");
    }

    @Test
    void clearing_uses_the_same_path_with_zero_max_age() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        cookies.clear(response, UUID.randomUUID());

        assertThat(response.getHeader("Set-Cookie")).contains("Path=/api/users/;").contains("Max-Age=0");
    }

    @Test
    void a_user_only_reads_the_cookie_with_their_own_name() {
        UUID ana = UUID.randomUUID();
        UUID beto = UUID.randomUUID();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie(TrustedDeviceCookieService.nameFor(beto), "beto-token"));

        assertThat(cookies.read(request, ana)).isNull();
        assertThat(cookies.read(request, beto)).isEqualTo("beto-token");
    }
}
