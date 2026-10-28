package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.SessionCookieService;
import ar.edu.utn.frc.tup.p4.usersservice.config.CookieProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContextResolver;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * LoginIT and SingleSessionRefreshIT call AuthService directly and never see an
 * HTTP header. This is the only test that inspects what the BROWSER actually
 * receives: the Set-Cookie headers and their attributes. The gateway and
 * frontend rely on HttpOnly/Path/SameSite (SessionCookieService) to prevent JS
 * from reading the cookie or sending it to another path, and on logout clearing
 * it with the SAME Path used when it was issued.
 *
 * <p>RANDOM_PORT plus the JDK HttpClient follows the same reasoning as OpenApiIT:
 * this depends on raw HTTP headers (multiple Set-Cookie headers in one response),
 * which MockMvc does not expose like a real socket.
 */
@Import(TestOtpSpy.Config.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SessionCookieIT extends AbstractIntegrationTest {

    private static final String SUF = "-" + UUID.randomUUID() + "@utn.edu.ar";
    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort int port;
    @Autowired UserRepository repo;
    @Autowired OrganizationRepository organizations;
    @Autowired PasswordEncoder encoder;
    @Autowired TestOtpSpy otpSpy;
    @Autowired CookieProperties cookieProperties;

    private User createActiveUser(String email, String password) {
        User user = User.create("Ana", "Perez", email, encoder.encode(password), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return repo.saveAndFlush(user);
    }

    private HttpResponse<String> post(String path, String body, String... headers)
            throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        for (int i = 0; i + 1 < headers.length; i += 2) {
            builder.header(headers[i], headers[i + 1]);
        }
        return CLIENT.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String cookieFrom(HttpResponse<String> response, String name) {
        return response.headers().allValues("set-cookie").stream()
                .filter(cookie -> cookie.startsWith(name + "="))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No Set-Cookie received for " + name));
    }

    /** Common assertion: HttpOnly, SameSite=Strict, and Secure according to CookieProperties. */
    private void assertCommonAttributes(String cookie) {
        assertThat(cookie).contains("HttpOnly").contains("SameSite=Strict");
        if (cookieProperties.secure()) {
            assertThat(cookie).contains("Secure");
        } else {
            assertThat(cookie).doesNotContain("Secure");
        }
    }

    @Test
    void twoFactorVerificationSetsHttpOnlyAccessAndRefreshCookiesWithTheirOwnPaths() throws Exception {
        createActiveUser("cookie1" + SUF, "validpassword1");

        var loginResponse = post("/api/users/public/platform/login",
                "{\"email\":\"cookie1" + SUF + "\",\"password\":\"validpassword1\"}");
        String challengeId = JSON.readTree(loginResponse.body()).get("challenge_id").asText();

        var verificationResponse = post("/api/users/public/platform/2fa/verify",
                "{\"challenge_id\":\"" + challengeId + "\",\"code\":\"" + otpSpy.lastCode() + "\"}");

        assertThat(verificationResponse.statusCode()).isEqualTo(200);
        // The body NO longer contains tokens (SessionResponse), only expires_in.
        assertThat(verificationResponse.body()).doesNotContain("access_token")
                .doesNotContain("refresh_token").contains("expires_in");

        List<String> setCookies = verificationResponse.headers().allValues("set-cookie");
        // Access, refresh and the device id the browser did not have yet.
        assertThat(setCookies).hasSize(3);
        String deviceCookie = cookieFrom(verificationResponse, ClientContextResolver.DEVICE_COOKIE);
        assertCommonAttributes(deviceCookie);
        assertThat(deviceCookie).contains("Path=/api/;");

        String accessCookie = cookieFrom(verificationResponse, SessionCookieService.PLATFORM_ACCESS_COOKIE);
        assertCommonAttributes(accessCookie);
        assertThat(accessCookie).contains("Path=/;");

        String refreshCookie = cookieFrom(verificationResponse, SessionCookieService.PLATFORM_REFRESH_COOKIE);
        assertCommonAttributes(refreshCookie);
        assertThat(refreshCookie).contains("Path=/api/users/;");
    }

    @Test
    void refreshRotatesTheRefreshCookieAndSendsItWithTheSamePath() throws Exception {
        createActiveUser("cookie2" + SUF, "validpassword1");

        var loginResponse = post("/api/users/public/platform/login",
                "{\"email\":\"cookie2" + SUF + "\",\"password\":\"validpassword1\"}");
        String challengeId = JSON.readTree(loginResponse.body()).get("challenge_id").asText();
        var verificationResponse = post("/api/users/public/platform/2fa/verify",
                "{\"challenge_id\":\"" + challengeId + "\",\"code\":\"" + otpSpy.lastCode() + "\"}");
        String refreshCookieValue = extractValue(
                cookieFrom(verificationResponse, SessionCookieService.PLATFORM_REFRESH_COOKIE));

        var refreshResponse = post("/api/users/public/platform/refresh", "",
                "Cookie", SessionCookieService.PLATFORM_REFRESH_COOKIE + "=" + refreshCookieValue);

        assertThat(refreshResponse.statusCode()).isEqualTo(200);
        String newRefreshCookie = cookieFrom(refreshResponse, SessionCookieService.PLATFORM_REFRESH_COOKIE);
        assertCommonAttributes(newRefreshCookie);
        assertThat(newRefreshCookie).contains("Path=/api/users/;");
        // It was rotated: the new jti differs from the one sent.
        assertThat(extractValue(newRefreshCookie)).isNotEqualTo(refreshCookieValue);
    }

    @Test
    void malformedRefreshCookieReturnsClosedSessionWithoutReachingRedis() throws Exception {
        var refreshResponse = post("/api/users/public/platform/refresh", "",
                "Cookie", SessionCookieService.PLATFORM_REFRESH_COOKIE + "=not-a-uuid");

        assertThat(refreshResponse.statusCode()).isEqualTo(401);
        assertThat(refreshResponse.body()).contains("session-closed");
    }

    @Test
    void a_platform_refresh_cannot_be_rotated_on_the_organization_route() throws Exception {
        createActiveUser("refresh-platform" + SUF, "validpassword1");
        String refresh = loginAndGetRefresh("/platform", "refresh-platform" + SUF,
                "validpassword1", null);

        var rejected = post("/api/users/public/auth/refresh", "{\"organization_slug\":\"tup\"}",
                "Cookie", SessionCookieService.REFRESH_COOKIE + "=" + refresh + "; "
                        + SessionCookieService.PLATFORM_REFRESH_COOKIE + "=" + refresh);

        assertThat(rejected.statusCode()).isEqualTo(401);
        assertThat(rejected.headers().allValues("set-cookie")).isEmpty();
        var accepted = post("/api/users/public/platform/refresh", "",
                "Cookie", SessionCookieService.PLATFORM_REFRESH_COOKIE + "=" + refresh);
        assertThat(accepted.statusCode()).isEqualTo(200);
    }

    @Test
    void an_organization_refresh_rejects_platform_and_other_organization_routes_without_consuming_it()
            throws Exception {
        Organization first = organizations.saveAndFlush(Organization.create(
                "refresh-a-" + UUID.randomUUID().toString().substring(0, 8), "First"));
        Organization second = organizations.saveAndFlush(Organization.create(
                "refresh-b-" + UUID.randomUUID().toString().substring(0, 8), "Second"));
        User user = User.createForOrganization(first.getId(), "Ana", "Perez",
                "refresh-org" + SUF, encoder.encode("validpassword1"), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(user);
        String refresh = loginAndGetRefresh("/auth", user.getEmail(), "validpassword1", first.getSlug());

        // The platform route reads its own cookie name, so the organization value is
        // either absent there or, when forced into that name, rejected by namespace.
        var platformRejected = post("/api/users/public/platform/refresh", "",
                "Cookie", SessionCookieService.PLATFORM_REFRESH_COOKIE + "=" + refresh);
        var crossOrganizationRejected = post("/api/users/public/auth/refresh",
                "{\"organization_slug\":\"" + second.getSlug() + "\"}",
                "Cookie", SessionCookieService.REFRESH_COOKIE + "=" + refresh);

        assertThat(platformRejected.statusCode()).isEqualTo(401);
        assertThat(platformRejected.headers().allValues("set-cookie")).isEmpty();
        assertThat(crossOrganizationRejected.statusCode()).isEqualTo(401);
        assertThat(crossOrganizationRejected.headers().allValues("set-cookie")).isEmpty();
        var accepted = post("/api/users/public/auth/refresh",
                "{\"organization_slug\":\"" + first.getSlug() + "\"}",
                "Cookie", SessionCookieService.REFRESH_COOKIE + "=" + refresh);
        assertThat(accepted.statusCode()).isEqualTo(200);
    }

    private String loginAndGetRefresh(String namespace, String email, String password, String organizationSlug)
            throws Exception {
        String loginBody = organizationSlug == null
                ? "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"
                : "{\"email\":\"" + email + "\",\"password\":\"" + password
                    + "\",\"organization_slug\":\"" + organizationSlug + "\"}";
        var login = post("/api/users/public" + namespace + "/login", loginBody);
        assertThat(login.statusCode()).isEqualTo(200);
        String challenge = JSON.readTree(login.body()).get("challenge_id").asText();
        String verifyBody = organizationSlug == null
                ? "{\"challenge_id\":\"" + challenge + "\",\"code\":\"" + otpSpy.lastCode() + "\"}"
                : "{\"challenge_id\":\"" + challenge + "\",\"code\":\"" + otpSpy.lastCode()
                    + "\",\"organization_slug\":\"" + organizationSlug + "\"}";
        var verified = post("/api/users/public" + namespace + "/2fa/verify", verifyBody);
        assertThat(verified.statusCode()).isEqualTo(200);
        String refreshCookie = organizationSlug == null
                ? SessionCookieService.PLATFORM_REFRESH_COOKIE
                : SessionCookieService.REFRESH_COOKIE;
        return extractValue(cookieFrom(verified, refreshCookie));
    }

    @Test
    void platformLogoutClearsOnlyThePlatformCookiesWithZeroMaxAgeAndTheSamePath() throws Exception {
        User user = createActiveUser("cookie3" + SUF, "validpassword1");

        var logoutResponse = post("/api/users/auth/logout", "",
                IdentityHeaders.PRINCIPAL_TYPE, "user",
                IdentityHeaders.USER_ID, user.getId().toString(),
                IdentityHeaders.USER_ROLES, Role.STUDENT.name(),
                IdentityHeaders.SESSION_ID, "test-session");

        assertThat(logoutResponse.statusCode()).isEqualTo(200);

        String accessClear = cookieFrom(logoutResponse, SessionCookieService.PLATFORM_ACCESS_COOKIE);
        assertCommonAttributes(accessClear);
        assertThat(accessClear).contains("Path=/;").contains("Max-Age=0");

        String refreshClear = cookieFrom(logoutResponse, SessionCookieService.PLATFORM_REFRESH_COOKIE);
        assertCommonAttributes(refreshClear);
        assertThat(refreshClear).contains("Path=/api/users/;").contains("Max-Age=0");
        assertThat(logoutResponse.headers().allValues("set-cookie"))
                .noneMatch(c -> c.startsWith(SessionCookieService.ACCESS_COOKIE + "=")
                        || c.startsWith(SessionCookieService.REFRESH_COOKIE + "="));
    }

    @Test
    void organizationLogoutClearsOnlyTheOrganizationCookies() throws Exception {
        Organization org = organizations.saveAndFlush(Organization.create(
                "logout-" + UUID.randomUUID().toString().substring(0, 8), "Logout"));
        User user = User.createForOrganization(org.getId(), "Ana", "Perez",
                "logout-org" + SUF, encoder.encode("validpassword1"), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(user);

        var logoutResponse = post("/api/users/auth/logout", "",
                IdentityHeaders.PRINCIPAL_TYPE, "user",
                IdentityHeaders.USER_ID, user.getId().toString(),
                IdentityHeaders.USER_ROLES, Role.STUDENT.name(),
                IdentityHeaders.SESSION_ID, "test-session",
                IdentityHeaders.ORGANIZATION_ID, org.getId().toString());

        assertThat(logoutResponse.statusCode()).isEqualTo(200);
        assertThat(cookieFrom(logoutResponse, SessionCookieService.ACCESS_COOKIE))
                .contains("Path=/;").contains("Max-Age=0");
        assertThat(cookieFrom(logoutResponse, SessionCookieService.REFRESH_COOKIE))
                .contains("Path=/api/users/;").contains("Max-Age=0");
        assertThat(logoutResponse.headers().allValues("set-cookie"))
                .noneMatch(c -> c.startsWith(SessionCookieService.PLATFORM_ACCESS_COOKIE + "=")
                        || c.startsWith(SessionCookieService.PLATFORM_REFRESH_COOKIE + "="));
    }

    @Test
    void platformAndOrganizationSessionsShareOneCookieJarWithoutInterfering() throws Exception {
        User platformUser = createActiveUser("jar-platform" + SUF, "validpassword1");
        Organization org = organizations.saveAndFlush(Organization.create(
                "jar-" + UUID.randomUUID().toString().substring(0, 8), "Jar"));
        User orgUser = User.createForOrganization(org.getId(), "Ana", "Perez",
                "jar-org" + SUF, encoder.encode("validpassword1"), Role.STUDENT, "v1");
        orgUser.forceStatusForTest(AccountStatus.ACTIVE);
        repo.saveAndFlush(orgUser);
        String platformRefresh = loginAndGetRefresh("/platform", "jar-platform" + SUF, "validpassword1", null);
        String orgRefresh = loginAndGetRefresh("/auth", orgUser.getEmail(), "validpassword1", org.getSlug());
        // What the browser would send to /api/users/: both refresh cookies at once.
        String jar = SessionCookieService.PLATFORM_REFRESH_COOKIE + "=" + platformRefresh + "; "
                + SessionCookieService.REFRESH_COOKIE + "=" + orgRefresh;

        var platformRefreshed = post("/api/users/public/platform/refresh", "", "Cookie", jar);
        var orgRefreshed = post("/api/users/public/auth/refresh",
                "{\"organization_slug\":\"" + org.getSlug() + "\"}", "Cookie", jar);

        assertThat(platformRefreshed.statusCode()).isEqualTo(200);
        assertThat(orgRefreshed.statusCode()).isEqualTo(200);
        // Each response only rotates its own namespace.
        assertThat(platformRefreshed.headers().allValues("set-cookie")).noneMatch(
                c -> c.startsWith(SessionCookieService.ACCESS_COOKIE + "=")
                        || c.startsWith(SessionCookieService.REFRESH_COOKIE + "="));
        assertThat(orgRefreshed.headers().allValues("set-cookie")).noneMatch(
                c -> c.startsWith(SessionCookieService.PLATFORM_ACCESS_COOKIE + "=")
                        || c.startsWith(SessionCookieService.PLATFORM_REFRESH_COOKIE + "="));
        String platformNext = extractValue(cookieFrom(platformRefreshed, SessionCookieService.PLATFORM_REFRESH_COOKIE));
        String orgNext = extractValue(cookieFrom(orgRefreshed, SessionCookieService.REFRESH_COOKIE));

        // Logging out of the platform session does not close the organization one.
        var platformLogout = post("/api/users/auth/logout", "",
                "Cookie", SessionCookieService.PLATFORM_REFRESH_COOKIE + "=" + platformNext,
                IdentityHeaders.PRINCIPAL_TYPE, "user",
                IdentityHeaders.USER_ID, platformUser.getId().toString(),
                IdentityHeaders.USER_ROLES, Role.STUDENT.name(),
                IdentityHeaders.SESSION_ID, "jar-platform-session");
        assertThat(platformLogout.statusCode()).isEqualTo(200);
        var orgStillWorks = post("/api/users/public/auth/refresh",
                "{\"organization_slug\":\"" + org.getSlug() + "\"}",
                "Cookie", SessionCookieService.REFRESH_COOKIE + "=" + orgNext);
        assertThat(orgStillWorks.statusCode()).isEqualTo(200);
        String orgLast = extractValue(cookieFrom(orgStillWorks, SessionCookieService.REFRESH_COOKIE));

        // The platform refresh died with its logout, and the organization one survives its own.
        var platformGone = post("/api/users/public/platform/refresh", "",
                "Cookie", SessionCookieService.PLATFORM_REFRESH_COOKIE + "=" + platformNext);
        assertThat(platformGone.statusCode()).isEqualTo(401);
        var orgStill = post("/api/users/public/auth/refresh",
                "{\"organization_slug\":\"" + org.getSlug() + "\"}",
                "Cookie", SessionCookieService.REFRESH_COOKIE + "=" + orgLast);
        assertThat(orgStill.statusCode()).isEqualTo(200);
    }

    @Test
    void logoutWithoutGatewaySessionIdentityIsForbidden() throws Exception {
        User user = createActiveUser("cookie4" + SUF, "validpassword1");

        var logoutResponse = post("/api/users/auth/logout", "",
                IdentityHeaders.PRINCIPAL_TYPE, "user",
                IdentityHeaders.USER_ID, user.getId().toString(),
                IdentityHeaders.USER_ROLES, Role.STUDENT.name());

        assertThat(logoutResponse.statusCode()).isEqualTo(403);
    }

    private String extractValue(String setCookieHeader) {
        String withoutName = setCookieHeader.substring(setCookieHeader.indexOf('=') + 1);
        return withoutName.substring(0, withoutName.indexOf(';'));
    }
}
