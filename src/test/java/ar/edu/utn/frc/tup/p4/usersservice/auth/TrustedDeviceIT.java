package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.SessionCookieService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TrustedDeviceCookieService;
import ar.edu.utn.frc.tup.p4.usersservice.config.CookieProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.IntegerParameterValue;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.TrustedDeviceLimitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DEC-56: trusted devices over real HTTP. A {@link Browser} keeps its own cookie jar, so the
 * tests read what the browser would receive (attributes included) and send back only what it
 * would send. The grace window is set to zero so a replay is a theft, not a lost race (the
 * race itself is covered by {@code RedisTrustedDeviceStoreIT}).
 */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = "users.trusted-device.reuse-grace=PT0S")
@Import(TestOtpSpy.Config.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TrustedDeviceIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "validpassword1";
    private static final String SUF = "-" + UUID.randomUUID() + "@utn.edu.ar";
    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String LOGIN = "/api/users/public/platform/login";
    private static final String VERIFY = "/api/users/public/platform/2fa/verify";
    private static final String ORG_LOGIN = "/api/users/public/auth/login";
    private static final String ORG_VERIFY = "/api/users/public/auth/2fa/verify";
    private static final String DEVICES = "/api/users/auth/trusted-devices";
    private static final String CHROME_WINDOWS =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/126.0 Safari/537.36";
    private static final String CHROME_ANDROID =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36";

    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired TermsVersionRepository terms;
    @Autowired OrganizationRepository organizations;
    @Autowired PasswordEncoder encoder;
    @Autowired TestOtpSpy otpSpy;
    @Autowired CookieProperties cookieProperties;
    @Autowired OutboxRepository outbox;
    @Autowired TrustedDeviceLimitProvider limit;

    private static int limitVersion = 1000;

    @AfterEach
    void restoreTheLimit() {
        setLimit(5);
    }

    private void setLimit(int value) {
        limit.reconcile(new IntegerParameterValue(value, ++limitVersion));
    }

    private User newUser(String tag) {
        User user = User.create("Ana", "Perez", tag + SUF, encoder.encode(PASSWORD), Role.STUDENT,
                terms.findByStatusAndDeletedAtIsNull(TermsVersionStatus.ACTIVE).orElseThrow().getVersionCode());
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return users.saveAndFlush(user);
    }

    /** One browser: a cookie jar and an operating system. */
    private final class Browser {
        private final Map<String, String> jar = new LinkedHashMap<>();
        private final String userAgent;

        Browser(String userAgent) {
            this.userAgent = userAgent;
        }

        HttpResponse<String> send(String method, String path, String body, String... headers) throws Exception {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + port + path))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", userAgent)
                    .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                            : HttpRequest.BodyPublishers.ofString(body));
            if (!jar.isEmpty()) {
                builder.header("Cookie", jar.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue())
                        .collect(Collectors.joining("; ")));
            }
            for (int i = 0; i + 1 < headers.length; i += 2) {
                builder.header(headers[i], headers[i + 1]);
            }
            HttpResponse<String> response = CLIENT.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            absorb(response);
            return response;
        }

        private void absorb(HttpResponse<String> response) {
            for (String header : response.headers().allValues("set-cookie")) {
                String name = header.substring(0, header.indexOf('='));
                String value = header.substring(header.indexOf('=') + 1, header.indexOf(';'));
                if (header.contains("Max-Age=0")) {
                    jar.remove(name);
                } else {
                    jar.put(name, value);
                }
            }
        }

        HttpResponse<String> login(User user, String password, boolean force) throws Exception {
            return send("POST", LOGIN, "{\"email\":\"" + user.getEmail() + "\",\"password\":\"" + password
                    + "\"" + (force ? ",\"force_challenge\":true" : "") + "}");
        }

        /** Password, code and "remember": the browser ends up trusted. */
        void trust(User user) throws Exception {
            HttpResponse<String> challenge = login(user, PASSWORD, false);
            assertThat(challenge.statusCode()).isEqualTo(200);
            String id = JSON.readTree(challenge.body()).get("challenge_id").asText();
            HttpResponse<String> verified = send("POST", VERIFY, "{\"challenge_id\":\"" + id + "\",\"code\":\""
                    + otpSpy.lastCode() + "\",\"remember_device\":true}");
            assertThat(verified.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(verified.body()).get("trusted_device").asBoolean()).isTrue();
        }

        String token(User user) {
            return jar.get(TrustedDeviceCookieService.nameFor(user.getId()));
        }

        HttpResponse<String> asUser(String method, String path, User user, String body) throws Exception {
            return send(method, path, body, IdentityHeaders.PRINCIPAL_TYPE, "user",
                    IdentityHeaders.USER_ID, user.getId().toString(),
                    IdentityHeaders.USER_ROLES, Role.STUDENT.name(),
                    IdentityHeaders.SESSION_ID, "test-session");
        }
    }

    private Browser windows() {
        return new Browser(CHROME_WINDOWS);
    }

    private static JsonNode body(HttpResponse<String> response) throws IOException {
        return JSON.readTree(response.body());
    }

    private static String setCookie(HttpResponse<String> response, String name) {
        return response.headers().allValues("set-cookie").stream().filter(c -> c.startsWith(name + "="))
                .findFirst().orElseThrow(() -> new AssertionError("No Set-Cookie for " + name));
    }

    private List<String> auditTypesOf(User user) {
        return outbox.findAll().stream()
                .filter(e -> e.getPayload().contains(user.getId().toString()))
                .map(e -> e.getEventType()).toList();
    }

    private long audit(User user, String type, String needle) {
        return outbox.findAll().stream()
                .filter(e -> type.equals(e.getEventType()) && e.getPayload().contains(user.getId().toString())
                        && e.getPayload().contains(needle)).count();
    }

    // ---- remembering ----

    @Test
    void the_login_offers_to_remember_and_the_verification_sets_a_per_user_cookie_with_the_right_attributes()
            throws Exception {
        User user = newUser("td1");
        Browser browser = windows();

        HttpResponse<String> challenge = browser.login(user, PASSWORD, false);
        assertThat(body(challenge).get("remember_device_allowed").asBoolean()).isTrue();
        String id = body(challenge).get("challenge_id").asText();
        HttpResponse<String> verified = browser.send("POST", VERIFY, "{\"challenge_id\":\"" + id
                + "\",\"code\":\"" + otpSpy.lastCode() + "\",\"remember_device\":true}");

        assertThat(body(verified).get("trusted_device").asBoolean()).isTrue();
        String cookie = setCookie(verified, TrustedDeviceCookieService.nameFor(user.getId()));
        assertThat(cookie).contains("Path=/api/users/;").contains("HttpOnly").contains("SameSite=Strict")
                .contains("Max-Age=864000").doesNotContain("Domain");
        assertThat(cookie.contains("Secure")).isEqualTo(cookieProperties.secure());
        assertThat(audit(user, "TRUSTED_DEVICE_ADDED", "Windows")).isEqualTo(1);
    }

    @Test
    void without_remember_nothing_is_trusted_and_the_response_says_so() throws Exception {
        User user = newUser("td2");
        Browser browser = windows();
        String id = body(browser.login(user, PASSWORD, false)).get("challenge_id").asText();

        HttpResponse<String> verified = browser.send("POST", VERIFY, "{\"challenge_id\":\"" + id
                + "\",\"code\":\"" + otpSpy.lastCode() + "\"}");

        assertThat(body(verified).get("trusted_device").asBoolean()).isFalse();
        assertThat(browser.token(user)).isNull();
    }

    // ---- skipping the second factor ----

    @Test
    void a_trusted_browser_skips_the_code_after_logout_and_rotates_the_token_on_every_use() throws Exception {
        User user = newUser("td3");
        Browser browser = windows();
        browser.trust(user);
        String first = browser.token(user);
        String codeBefore = otpSpy.lastCode();

        // The logout does not clear the trust.
        HttpResponse<String> logout = browser.asUser("POST", "/api/users/auth/logout", user, null);
        assertThat(logout.statusCode()).isEqualTo(200);
        assertThat(logout.headers().allValues("set-cookie").stream()
                .anyMatch(c -> c.startsWith(TrustedDeviceCookieService.COOKIE_PREFIX))).isFalse();
        assertThat(browser.token(user)).isEqualTo(first);

        HttpResponse<String> again = browser.login(user, PASSWORD, false);

        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(body(again).has("challenge_id")).isFalse();
        assertThat(body(again).get("expires_in").asLong()).isPositive();
        assertThat(body(again).get("trusted_device").asBoolean()).isTrue();
        assertThat(setCookie(again, SessionCookieService.PLATFORM_ACCESS_COOKIE)).isNotBlank();
        assertThat(setCookie(again, SessionCookieService.PLATFORM_REFRESH_COOKIE)).isNotBlank();
        assertThat(browser.token(user)).isNotEqualTo(first);
        // No code was sent: the second factor was really skipped.
        assertThat(otpSpy.lastCode()).isEqualTo(codeBefore);
    }

    @Test
    void a_wrong_password_with_a_valid_cookie_is_a_plain_401_and_the_token_is_not_consumed() throws Exception {
        User user = newUser("td4");
        Browser browser = windows();
        browser.trust(user);
        String token = browser.token(user);

        HttpResponse<String> wrong = browser.login(user, "wrong-password", false);

        assertThat(wrong.statusCode()).isEqualTo(401);
        assertThat(browser.token(user)).isEqualTo(token);
        assertThat(browser.login(user, PASSWORD, false).statusCode()).isEqualTo(200);
    }

    @Test
    void force_challenge_ignores_the_cookie_sends_the_code_and_neither_rotates_nor_clears_it() throws Exception {
        User user = newUser("td5");
        Browser browser = windows();
        browser.trust(user);
        String token = browser.token(user);

        HttpResponse<String> forced = browser.login(user, PASSWORD, true);

        assertThat(body(forced).has("challenge_id")).isTrue();
        assertThat(browser.token(user)).isEqualTo(token);
        assertThat(browser.login(user, PASSWORD, false).statusCode()).isEqualTo(200);
    }

    @Test
    void the_cookie_of_one_user_never_logs_in_another_and_each_user_keeps_their_own() throws Exception {
        User ana = newUser("td6a");
        User beto = newUser("td6b");
        Browser shared = windows();
        shared.trust(ana);
        shared.trust(beto);

        assertThat(TrustedDeviceCookieService.nameFor(ana.getId()))
                .isNotEqualTo(TrustedDeviceCookieService.nameFor(beto.getId()));
        assertThat(shared.token(ana)).isNotNull().isNotEqualTo(shared.token(beto));
        assertThat(body(shared.login(ana, PASSWORD, false)).has("expires_in")).isTrue();
        assertThat(body(shared.login(beto, PASSWORD, false)).has("expires_in")).isTrue();

        Browser stranger = windows();
        stranger.trust(ana);
        // A user without a cookie of their own gets the challenge, whatever else the jar holds.
        assertThat(body(stranger.login(beto, PASSWORD, false)).has("challenge_id")).isTrue();
    }

    @Test
    void a_cookie_carrying_another_users_token_is_ignored_without_touching_that_user() throws Exception {
        User ana = newUser("td7a");
        User beto = newUser("td7b");
        Browser anaBrowser = windows();
        anaBrowser.trust(ana);
        Browser betoBrowser = windows();
        betoBrowser.trust(beto);
        Browser forger = windows();
        forger.jar.put(TrustedDeviceCookieService.nameFor(ana.getId()), betoBrowser.token(beto));

        HttpResponse<String> attempt = forger.login(ana, PASSWORD, false);

        assertThat(body(attempt).has("challenge_id")).isTrue();
        assertThat(body(betoBrowser.login(beto, PASSWORD, false)).has("expires_in")).isTrue();
        assertThat(body(anaBrowser.login(ana, PASSWORD, false)).has("expires_in")).isTrue();
    }

    @Test
    void a_malformed_cookie_is_treated_as_absent_and_deleted() throws Exception {
        User user = newUser("td8");
        Browser browser = windows();
        browser.jar.put(TrustedDeviceCookieService.nameFor(user.getId()), "x".repeat(10));

        HttpResponse<String> response = browser.login(user, PASSWORD, false);

        assertThat(body(response).has("challenge_id")).isTrue();
        assertThat(setCookie(response, TrustedDeviceCookieService.nameFor(user.getId())))
                .contains("Max-Age=0").contains("Path=/api/users/;");
    }

    @Test
    void another_operating_system_does_not_skip_the_code_and_does_not_revoke() throws Exception {
        User user = newUser("td9");
        Browser desktop = windows();
        desktop.trust(user);
        Browser phone = new Browser(CHROME_ANDROID);
        phone.jar.put(TrustedDeviceCookieService.nameFor(user.getId()), desktop.token(user));

        assertThat(body(phone.login(user, PASSWORD, false)).has("challenge_id")).isTrue();

        assertThat(body(desktop.login(user, PASSWORD, false)).has("expires_in")).isTrue();
    }

    @Test
    void replaying_a_rotated_token_revokes_every_device_audits_the_theft_and_asks_for_the_code()
            throws Exception {
        User user = newUser("td10");
        Browser owner = windows();
        owner.trust(user);
        Browser other = windows();
        other.trust(user);
        String stolen = owner.token(user);
        assertThat(body(owner.login(user, PASSWORD, false)).has("expires_in")).isTrue();
        Thread.sleep(5);
        Browser thief = windows();
        thief.jar.put(TrustedDeviceCookieService.nameFor(user.getId()), stolen);

        HttpResponse<String> replay = thief.login(user, PASSWORD, false);

        assertThat(body(replay).has("challenge_id")).isTrue();
        assertThat(setCookie(replay, TrustedDeviceCookieService.nameFor(user.getId()))).contains("Max-Age=0");
        assertThat(body(owner.login(user, PASSWORD, false)).has("challenge_id")).isTrue();
        assertThat(body(other.login(user, PASSWORD, false)).has("challenge_id")).isTrue();
        assertThat(audit(user, "TRUSTED_DEVICE_THEFT_DETECTED", "revoked_devices")).isEqualTo(1);
        assertThat(audit(user, "TRUSTED_DEVICE_REMOVED", "SECURITY")).isEqualTo(2);
    }

    @Test
    void a_login_that_forces_a_password_change_does_not_offer_to_remember_the_device() throws Exception {
        User user = newUser("td-pwd");
        user.requirePasswordChange();
        users.saveAndFlush(user);
        Browser browser = windows();

        HttpResponse<String> challenge = browser.login(user, PASSWORD, false);

        assertThat(body(challenge).has("challenge_id")).isTrue();
        assertThat(body(challenge).get("remember_device_allowed").asBoolean()).isFalse();
    }

    @Test
    void an_explicit_remember_during_a_forced_password_change_does_not_register_a_device() throws Exception {
        User user = newUser("td-pwd-verify");
        user.requirePasswordChange();
        users.saveAndFlush(user);
        Browser browser = windows();
        String id = body(browser.login(user, PASSWORD, false)).get("challenge_id").asText();

        HttpResponse<String> verified = browser.send("POST", VERIFY, "{\"challenge_id\":\"" + id
                + "\",\"code\":\"" + otpSpy.lastCode() + "\",\"remember_device\":true}");

        assertThat(verified.statusCode()).isEqualTo(200);
        assertThat(body(verified).get("trusted_device").asBoolean()).isFalse();
        assertThat(browser.token(user)).isNull();
    }

    @Test
    void an_organization_login_follows_the_same_rule_with_and_without_a_forced_change() throws Exception {
        Organization org = organizations.saveAndFlush(Organization.create(
                "td-" + UUID.randomUUID().toString().substring(0, 8), "Trusted devices"));
        User free = orgUser(org, "free");
        User forced = orgUser(org, "forced");
        forced.requirePasswordChange();
        users.saveAndFlush(forced);

        Browser freeBrowser = windows();
        HttpResponse<String> freeChallenge = freeBrowser.send("POST", ORG_LOGIN, orgLogin(free, org));
        assertThat(body(freeChallenge).get("remember_device_allowed").asBoolean()).isTrue();
        HttpResponse<String> freeVerified = freeBrowser.send("POST", ORG_VERIFY,
                orgVerify(freeChallenge, org, true));
        assertThat(body(freeVerified).get("trusted_device").asBoolean()).isTrue();

        Browser forcedBrowser = windows();
        HttpResponse<String> forcedChallenge = forcedBrowser.send("POST", ORG_LOGIN, orgLogin(forced, org));
        assertThat(body(forcedChallenge).get("remember_device_allowed").asBoolean()).isFalse();
        HttpResponse<String> forcedVerified = forcedBrowser.send("POST", ORG_VERIFY,
                orgVerify(forcedChallenge, org, true));
        assertThat(body(forcedVerified).get("trusted_device").asBoolean()).isFalse();
        assertThat(forcedBrowser.token(forced)).isNull();
    }

    @Test
    void each_organization_decides_on_its_own_and_one_turning_it_off_does_not_touch_another() throws Exception {
        Organization off = organizations.saveAndFlush(Organization.create(
                "td-" + UUID.randomUUID().toString().substring(0, 8), "Turns it off"));
        Organization on = organizations.saveAndFlush(Organization.create(
                "td-" + UUID.randomUUID().toString().substring(0, 8), "Keeps it on"));
        User offUser = orgUser(off, "off");
        User onUser = orgUser(on, "on");

        Browser offBrowser = windows();
        HttpResponse<String> first = offBrowser.send("POST", ORG_LOGIN, orgLogin(offUser, off));
        offBrowser.send("POST", ORG_VERIFY, orgVerify(first, off, true));
        assertThat(offBrowser.token(offUser)).isNotNull();
        Browser onBrowser = windows();
        HttpResponse<String> other = onBrowser.send("POST", ORG_LOGIN, orgLogin(onUser, on));
        onBrowser.send("POST", ORG_VERIFY, orgVerify(other, on, true));

        off.setTrustedDevicesMax(0);
        organizations.saveAndFlush(off);

        HttpResponse<String> offAgain = offBrowser.send("POST", ORG_LOGIN, orgLogin(offUser, off));
        assertThat(body(offAgain).has("challenge_id")).isTrue();
        assertThat(body(offAgain).get("remember_device_allowed").asBoolean()).isFalse();
        assertThat(offBrowser.token(offUser)).isNull();
        HttpResponse<String> onAgain = onBrowser.send("POST", ORG_LOGIN, orgLogin(onUser, on));
        assertThat(body(onAgain).has("challenge_id")).isFalse();
    }

    private User orgUser(Organization org, String tag) {
        User user = User.createForOrganization(org.getId(), "Org", "User", tag + SUF, encoder.encode(PASSWORD),
                Role.STUDENT, terms.findByStatusAndDeletedAtIsNull(TermsVersionStatus.ACTIVE).orElseThrow()
                        .getVersionCode());
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return users.saveAndFlush(user);
    }

    private static String orgLogin(User user, Organization org) {
        return "{\"email\":\"" + user.getEmail() + "\",\"password\":\"" + PASSWORD
                + "\",\"organization_slug\":\"" + org.getSlug() + "\"}";
    }

    private String orgVerify(HttpResponse<String> challenge, Organization org, boolean remember) throws Exception {
        return "{\"challenge_id\":\"" + body(challenge).get("challenge_id").asText() + "\",\"code\":\""
                + otpSpy.lastCode() + "\",\"organization_slug\":\"" + org.getSlug()
                + "\",\"remember_device\":" + remember + "}";
    }

    // ---- the limit ----

    @Test
    void with_the_feature_off_nothing_is_offered_remembered_or_honoured_and_it_does_not_come_back()
            throws Exception {
        User user = newUser("td11");
        Browser browser = windows();
        browser.trust(user);

        setLimit(0);
        HttpResponse<String> challenge = browser.login(user, PASSWORD, false);
        assertThat(body(challenge).has("challenge_id")).isTrue();
        assertThat(body(challenge).get("remember_device_allowed").asBoolean()).isFalse();
        String id = body(challenge).get("challenge_id").asText();
        HttpResponse<String> verified = browser.send("POST", VERIFY, "{\"challenge_id\":\"" + id
                + "\",\"code\":\"" + otpSpy.lastCode() + "\",\"remember_device\":true}");
        assertThat(body(verified).get("trusted_device").asBoolean()).isFalse();
        assertThat(browser.token(user)).isNull();

        setLimit(5);
        assertThat(body(browser.login(user, PASSWORD, false)).has("challenge_id")).isTrue();
        assertThat(audit(user, "TRUSTED_DEVICE_REMOVED", "LIMIT_REDUCED")).isEqualTo(1);
    }

    @Test
    void lowering_the_limit_keeps_the_most_recently_used_and_tells_the_list_how_many_went()
            throws Exception {
        User user = newUser("td12");
        Browser oldest = windows();
        oldest.trust(user);
        Browser middle = windows();
        middle.trust(user);
        Browser newest = windows();
        newest.trust(user);

        setLimit(2);
        HttpResponse<String> list = newest.asUser("GET", DEVICES, user, null);

        assertThat(list.statusCode()).isEqualTo(200);
        assertThat(list.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(body(list).get("max_devices").asInt()).isEqualTo(2);
        assertThat(body(list).get("trimmed").asInt()).isEqualTo(1);
        assertThat(body(list).get("items")).hasSize(2);
        assertThat(body(oldest.login(user, PASSWORD, false)).has("challenge_id")).isTrue();
        assertThat(body(newest.login(user, PASSWORD, false)).has("expires_in")).isTrue();
        assertThat(audit(user, "TRUSTED_DEVICE_REMOVED", "LIMIT_REDUCED")).isEqualTo(1);
    }

    @Test
    void registering_at_the_limit_evicts_the_least_recently_used() throws Exception {
        User user = newUser("td13");
        setLimit(2);
        Browser first = windows();
        first.trust(user);
        Browser second = windows();
        second.trust(user);
        Browser third = windows();
        third.trust(user);

        assertThat(body(first.login(user, PASSWORD, false)).has("challenge_id")).isTrue();
        assertThat(body(second.login(user, PASSWORD, false)).has("expires_in")).isTrue();
        assertThat(audit(user, "TRUSTED_DEVICE_REMOVED", "EVICTED")).isEqualTo(1);
    }

    // ---- list and revoke ----

    @Test
    void the_list_shows_labels_marks_the_current_device_and_never_leaks_the_token() throws Exception {
        User user = newUser("td14");
        Browser browser = windows();
        browser.trust(user);
        Browser phone = new Browser(CHROME_ANDROID);
        phone.trust(user);

        HttpResponse<String> list = browser.asUser("GET", DEVICES, user, null);

        JsonNode items = body(list).get("items");
        assertThat(items).hasSize(2);
        long current = 0;
        for (JsonNode item : items) {
            assertThat(item.has("id")).isTrue();
            assertThat(item.has("last_used_at")).isTrue();
            assertThat(item.has("created_at")).isTrue();
            current += item.get("current").asBoolean() ? 1 : 0;
        }
        assertThat(current).isEqualTo(1);
        assertThat(list.body()).contains("Windows").contains("Android").contains("Chrome")
                .doesNotContain(browser.token(user)).doesNotContain("Mozilla").doesNotContain("token");
    }

    @Test
    void revoking_the_current_device_is_a_204_that_deletes_its_cookie_and_asks_for_the_code_next_time()
            throws Exception {
        User user = newUser("td15");
        Browser browser = windows();
        browser.trust(user);
        String id = body(browser.asUser("GET", DEVICES, user, null)).get("items").get(0).get("id").asText();

        HttpResponse<String> deleted = browser.asUser("DELETE", DEVICES + "/" + id, user, null);

        assertThat(deleted.statusCode()).isEqualTo(204);
        assertThat(setCookie(deleted, TrustedDeviceCookieService.nameFor(user.getId())))
                .contains("Max-Age=0").contains("Path=/api/users/;");
        assertThat(body(browser.login(user, PASSWORD, false)).has("challenge_id")).isTrue();
        assertThat(audit(user, "TRUSTED_DEVICE_REMOVED", "USER")).isEqualTo(1);
    }

    @Test
    void revoking_an_unknown_foreign_or_malformed_id_answers_the_same_404() throws Exception {
        User ana = newUser("td16a");
        User beto = newUser("td16b");
        Browser anaBrowser = windows();
        anaBrowser.trust(ana);
        Browser betoBrowser = windows();
        betoBrowser.trust(beto);
        String anasId = body(anaBrowser.asUser("GET", DEVICES, ana, null)).get("items").get(0).get("id").asText();

        List<String> ids = List.of(anasId, UUID.randomUUID().toString(), "not-a-uuid", "12345");
        for (String id : ids) {
            HttpResponse<String> response = betoBrowser.asUser("DELETE", DEVICES + "/" + id, beto, null);
            assertThat(response.statusCode()).as(id).isEqualTo(404);
            assertThat(response.body()).as(id).contains("trusted-device-not-found");
        }
        assertThat(body(anaBrowser.login(ana, PASSWORD, false)).has("expires_in")).isTrue();
    }

    @Test
    void revoking_all_removes_every_device_the_current_one_included_and_is_idempotent() throws Exception {
        User user = newUser("td17");
        Browser one = windows();
        one.trust(user);
        Browser two = windows();
        two.trust(user);

        HttpResponse<String> all = one.asUser("DELETE", DEVICES, user, null);

        assertThat(all.statusCode()).isEqualTo(204);
        assertThat(setCookie(all, TrustedDeviceCookieService.nameFor(user.getId()))).contains("Max-Age=0");
        assertThat(body(one.login(user, PASSWORD, false)).has("challenge_id")).isTrue();
        assertThat(body(two.login(user, PASSWORD, false)).has("challenge_id")).isTrue();
        assertThat(one.asUser("DELETE", DEVICES, user, null).statusCode()).isEqualTo(204);
        assertThat(audit(user, "TRUSTED_DEVICE_REMOVED", "USER")).isEqualTo(2);
    }

    @Test
    void a_service_principal_cannot_use_the_routes_and_it_is_a_403_never_a_401() throws Exception {
        Browser browser = windows();

        HttpResponse<String> response = browser.send("GET", DEVICES, null,
                IdentityHeaders.PRINCIPAL_TYPE, "service", IdentityHeaders.SERVICE_ID, "some-service",
                IdentityHeaders.SERVICE_SCOPES, "MS");

        assertThat(response.statusCode()).isEqualTo(403);
    }

    // ---- rename ----

    private HttpResponse<String> rename(Browser browser, User user, String id, String json) throws Exception {
        return browser.asUser("PATCH", DEVICES + "/" + id, user, json);
    }

    @Test
    void renaming_returns_the_item_shows_up_in_the_list_and_can_be_cleared() throws Exception {
        User user = newUser("td20");
        Browser browser = windows();
        browser.trust(user);
        JsonNode before = body(browser.asUser("GET", DEVICES, user, null)).get("items").get(0);
        assertThat(before.get("name").isNull()).isTrue();
        String id = before.get("id").asText();

        HttpResponse<String> renamed = rename(browser, user, id, "{\"name\":\"  Notebook de casa \"}");

        assertThat(renamed.statusCode()).isEqualTo(200);
        assertThat(renamed.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(body(renamed).get("name").asText()).isEqualTo("Notebook de casa");
        assertThat(body(renamed).get("current").asBoolean()).isTrue();
        assertThat(body(renamed).get("created_at").asText()).isEqualTo(before.get("created_at").asText());
        assertThat(body(renamed).get("last_used_at").asText()).isEqualTo(before.get("last_used_at").asText());
        assertThat(body(browser.asUser("GET", DEVICES, user, null)).get("items").get(0).get("name").asText())
                .isEqualTo("Notebook de casa");
        // The trust still works, and a blank name clears the label.
        assertThat(body(browser.login(user, PASSWORD, false)).has("expires_in")).isTrue();
        assertThat(body(rename(browser, user, id, "{\"name\":\"   \"}")).get("name").isNull()).isTrue();
        assertThat(body(rename(browser, user, id, "{\"name\":\"x\"}")).get("name").asText()).isEqualTo("x");
        assertThat(body(rename(browser, user, id, "{\"name\":null}")).get("name").isNull()).isTrue();
        assertThat(auditTypesOf(user)).doesNotContain("TRUSTED_DEVICE_RENAMED");
    }

    @Test
    void a_label_over_forty_characters_or_with_control_characters_is_a_400_validation() throws Exception {
        User user = newUser("td21");
        Browser browser = windows();
        browser.trust(user);
        String id = body(browser.asUser("GET", DEVICES, user, null)).get("items").get(0).get("id").asText();

        assertThat(rename(browser, user, id, "{\"name\":\"" + "a".repeat(40) + "\"}").statusCode()).isEqualTo(200);
        for (String bad : new String[] {"a".repeat(41), "a\\tb", "a\\nb", "a\\u0000b"}) {
            HttpResponse<String> response = rename(browser, user, id, "{\"name\":\"" + bad + "\"}");
            assertThat(response.statusCode()).as(bad).isEqualTo(400);
            assertThat(response.body()).as(bad).contains("validation");
        }
    }

    @Test
    void renaming_a_foreign_unknown_or_malformed_id_is_the_same_404() throws Exception {
        User ana = newUser("td22a");
        User beto = newUser("td22b");
        Browser anaBrowser = windows();
        anaBrowser.trust(ana);
        Browser betoBrowser = windows();
        betoBrowser.trust(beto);
        String anasId = body(anaBrowser.asUser("GET", DEVICES, ana, null)).get("items").get(0).get("id").asText();

        for (String id : List.of(anasId, UUID.randomUUID().toString(), "not-a-uuid")) {
            HttpResponse<String> response = rename(betoBrowser, beto, id, "{\"name\":\"x\"}");
            assertThat(response.statusCode()).as(id).isEqualTo(404);
            assertThat(response.body()).as(id).contains("trusted-device-not-found");
        }
        assertThat(body(anaBrowser.asUser("GET", DEVICES, ana, null)).get("items").get(0).get("name").isNull())
                .isTrue();
    }

    // ---- account changes and logs ----

    @Test
    void changing_the_password_revokes_every_trusted_device() throws Exception {
        User user = newUser("td18");
        Browser browser = windows();
        browser.trust(user);

        HttpResponse<String> changed = browser.asUser("POST", "/api/users/auth/password/change", user,
                "{\"current_password\":\"" + PASSWORD + "\",\"new_password\":\"anotherValidPass9\"}");

        assertThat(changed.statusCode()).isEqualTo(200);
        assertThat(browser.token(user)).isNull();
        assertThat(body(browser.login(user, "anotherValidPass9", false)).has("challenge_id")).isTrue();
        assertThat(auditTypesOf(user)).contains("TRUSTED_DEVICE_ADDED");
    }

    @Test
    void the_cookie_value_never_reaches_the_logs(CapturedOutput output) throws Exception {
        User user = newUser("td19");
        Browser browser = windows();
        browser.trust(user);
        String token = browser.token(user);
        browser.login(user, PASSWORD, false);
        browser.send("POST", LOGIN, "{\"email\":\"" + user.getEmail() + "\",\"password\":\"" + PASSWORD + "\"}",
                "Cookie", TrustedDeviceCookieService.nameFor(user.getId()) + "=" + token);

        assertThat(output.getAll()).doesNotContain(token);
    }
}
