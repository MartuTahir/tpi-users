package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.UserTotpRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.DeviceHistoryStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.config.CookieProperties;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecretCipher;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.TotpGenerator;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.support.MutableClock;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The login over real HTTP for a user who answers with an authenticator app:
 * what the first phase says, that no e-mail is queued, and what the second
 * phase accepts and refuses. RANDOM_PORT for the same reason as
 * SessionCookieIT: it reads raw Set-Cookie headers.
 */
@Import(LoginTotpIT.TestClock.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LoginTotpIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "validpassword1";
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Replaces the system clock for this test class only. */
    @TestConfiguration
    static class TestClock {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(START);
        }
    }

    @LocalServerPort int port;
    @Autowired TotpService totp;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired UserTotpRepository totps;
    @Autowired SecretCipher cipher;
    @Autowired MutableClock clock;
    @Autowired OutboxRepository outbox;
    @Autowired DeviceHistoryStore devices;
    @Autowired TokenStore sessions;
    @Autowired CookieProperties cookieProperties;

    @BeforeEach
    void resetClock() {
        clock.set(START);
    }

    private User newUser() {
        User user = User.create("Ana", "Perez", "http" + UUID.randomUUID() + "@utn.edu.ar",
                encoder.encode(PASSWORD), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return users.saveAndFlush(user);
    }

    private String codeNow(UUID userId) {
        byte[] secret = cipher.decrypt(userId, totps.findByUserIdAndDisabledAtIsNull(userId).orElseThrow().sealed());
        return TotpGenerator.code(secret, TotpGenerator.step(clock.instant()));
    }

    /** Enrols, confirms and moves on a step; returns the user and the recovery codes. */
    private record Enrolled(User user, List<String> recoveryCodes) { }

    private Enrolled userWithTotp() {
        User user = newUser();
        totp.setup(user.getId(), PASSWORD);
        List<String> codes = totp.confirm(user.getId(), codeNow(user.getId()));
        clock.advance(Duration.ofSeconds(TotpGenerator.PERIOD_SECONDS));
        return new Enrolled(user, codes);
    }

    private HttpResponse<String> post(String path, String body) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode login(User user) throws Exception {
        HttpResponse<String> response = post("/api/users/public/platform/login",
                "{\"email\":\"" + user.getEmail() + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(response.statusCode()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private HttpResponse<String> verify(String challengeId, String code) throws Exception {
        return post("/api/users/public/platform/2fa/verify",
                "{\"challenge_id\":\"" + challengeId + "\",\"code\":\"" + code + "\"}");
    }

    private String typeOf(HttpResponse<String> response) throws IOException {
        return JSON.readTree(response.body()).get("type").asText();
    }

    private boolean mailQueuedFor(String email) {
        return outbox.findAll().stream().anyMatch(e -> e.getPayload().contains(email));
    }

    @Test
    void aUserWithoutTotpSeesTheEmailMethodAndTheMaskedAddress() throws Exception {
        User user = newUser();

        JsonNode body = login(user);

        assertThat(body.get("second_factor").asText()).isEqualTo("EMAIL");
        assertThat(body.get("masked_email").asText()).isNotBlank();
        assertThat(body.get("channel").asText()).isEqualTo("INSTITUTIONAL");
        assertThat(mailQueuedFor(user.getEmail())).isTrue();
    }

    @Test
    void aUserWithTotpIsToldToUseTheAppAndNoEmailIsQueued() throws Exception {
        User user = userWithTotp().user();

        JsonNode body = login(user);

        assertThat(body.get("second_factor").asText()).isEqualTo("TOTP");
        assertThat(body.get("challenge_id").asText()).isNotBlank();
        assertThat(body.get("masked_email").isNull()).isTrue();
        assertThat(body.get("channel").isNull()).isTrue();
        assertThat(body.get("alternate_available").asBoolean()).isFalse();
        assertThat(body.get("message").asText()).contains("app");
        assertThat(mailQueuedFor(user.getEmail())).isFalse();
    }

    @Test
    void theAppCodeCompletesTheLoginAndSetsTheCookies() throws Exception {
        User user = userWithTotp().user();
        String challenge = login(user).get("challenge_id").asText();

        HttpResponse<String> response = verify(challenge, codeNow(user.getId()));

        assertLoginCookiesAndDevice(response, user);
    }

    @Test
    void theSameCodeCannotBeUsedForASecondLogin() throws Exception {
        User user = userWithTotp().user();
        String code = codeNow(user.getId());
        assertThat(verify(login(user).get("challenge_id").asText(), code).statusCode()).isEqualTo(200);

        HttpResponse<String> replay = verify(login(user).get("challenge_id").asText(), code);

        assertThat(replay.statusCode()).isEqualTo(400);
        assertThat(typeOf(replay)).endsWith("invalid-code");
    }

    @Test
    void aWrongCodeAnswersLikeAnUnknownChallenge() throws Exception {
        User user = userWithTotp().user();
        String challenge = login(user).get("challenge_id").asText();

        HttpResponse<String> wrong = verify(challenge, "000000");
        HttpResponse<String> unknown = verify(UUID.randomUUID().toString(), "000000");

        assertThat(wrong.statusCode()).isEqualTo(unknown.statusCode()).isEqualTo(400);
        assertThat(typeOf(wrong)).isEqualTo(typeOf(unknown)).endsWith("invalid-code");
        assertThat(JSON.readTree(wrong.body()).get("title")).isEqualTo(JSON.readTree(unknown.body()).get("title"));
    }

    @Test
    void aRecoveryCodeLogsInOnceInAnyFormat() throws Exception {
        Enrolled enrolled = userWithTotp();
        String recovery = enrolled.recoveryCodes().get(0);

        HttpResponse<String> first = verify(login(enrolled.user()).get("challenge_id").asText(),
                recovery.toLowerCase().replace("-", ""));
        HttpResponse<String> second = verify(login(enrolled.user()).get("challenge_id").asText(), recovery);

        assertLoginCookiesAndDevice(first, enrolled.user());
        assertThat(second.statusCode()).isEqualTo(400);
        assertThat(typeOf(second)).endsWith("invalid-code");
        assertThat(second.headers().allValues("Set-Cookie")).isEmpty();
    }

    private void assertLoginCookiesAndDevice(HttpResponse<String> response, User user) throws Exception {
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(response.body()).fieldNames()).toIterable().containsExactlyInAnyOrder("expires_in", "trusted_device");
        assertThat(response.headers().allValues("Set-Cookie")).hasSize(3)
                .anyMatch(cookie -> cookie.startsWith("fu_pat=") && cookie.contains("Path=/;"))
                .anyMatch(cookie -> cookie.startsWith("fu_prt=") && cookie.contains("Path=/api/users/;"))
                .allSatisfy(cookie -> {
                    assertThat(cookie).contains("HttpOnly", "SameSite=Strict", "Max-Age=");
                    assertThat(cookie.contains("Secure")).isEqualTo(cookieProperties.secure());
                });
        String cookie = response.headers().allValues("Set-Cookie").stream()
                .filter(value -> value.startsWith("fu_did=")).findFirst().orElseThrow();
        assertThat(cookie).contains("Path=/api/;");
        String device = cookie.substring("fu_did=".length(), cookie.indexOf(';'));
        assertThat(UUID.fromString(device).toString()).isEqualTo(device);
        assertThat(devices.devicesOf(user.getId(), Instant.now())).containsOnlyKeys(device);
        assertThat(sessions.findSessions(user.getId())).hasSize(1);
    }

    @Test
    void aRecoveryCodePastedWithSpacesOrALineBreakStillWorks() throws Exception {
        Enrolled enrolled = userWithTotp();
        List<String> codes = enrolled.recoveryCodes();

        HttpResponse<String> spaced = verify(login(enrolled.user()).get("challenge_id").asText(),
                codes.get(0).replace("-", " "));
        HttpResponse<String> wrapped = verify(login(enrolled.user()).get("challenge_id").asText(),
                " " + codes.get(1) + "\\n");

        assertThat(spaced.statusCode()).isEqualTo(200);
        assertThat(wrapped.statusCode()).isEqualTo(200);
    }

    @Test
    void aCodeThatIsNeitherSixDigitsNorARecoveryCodeFailsValidation() throws Exception {
        User user = userWithTotp().user();
        String challenge = login(user).get("challenge_id").asText();

        HttpResponse<String> response = verify(challenge, "abc");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(typeOf(response)).endsWith("validation");
    }

    @Test
    void theAlternateMailboxEndpointRefusesAnAppChallengeLikeAnUnknownOne() throws Exception {
        User user = userWithTotp().user();
        String challenge = login(user).get("challenge_id").asText();

        HttpResponse<String> forApp = post("/api/users/public/platform/2fa/alternate",
                "{\"challenge_id\":\"" + challenge + "\",\"channel\":\"INSTITUTIONAL\"}");
        HttpResponse<String> unknown = post("/api/users/public/platform/2fa/alternate",
                "{\"challenge_id\":\"" + UUID.randomUUID() + "\",\"channel\":\"INSTITUTIONAL\"}");

        assertThat(forApp.statusCode()).isEqualTo(unknown.statusCode()).isEqualTo(400);
        assertThat(typeOf(forApp)).isEqualTo(typeOf(unknown)).endsWith("invalid-code");
        assertThat(mailQueuedFor(user.getEmail())).isFalse();
    }

    @Test
    void repeatedWrongCodesEndInTooManyAttempts() throws Exception {
        User user = userWithTotp().user();
        // A failed code does not consume the challenge, and every login spends
        // the separate budget of issued challenges, so one challenge is enough.
        String challenge = login(user).get("challenge_id").asText();

        boolean locked = false;
        for (int i = 0; i < 12 && !locked; i++) {
            locked = verify(challenge, "000000").statusCode() == 429;
        }

        assertThat(locked).as("a 429 appears after repeated failures").isTrue();
        assertThat(verify(challenge, codeNow(user.getId())).statusCode())
                .as("a valid code is refused while locked").isEqualTo(429);
    }

    @Test
    void twoRequestsWithTheSameCodeLetExactlyOneIn() throws Exception {
        User user = userWithTotp().user();
        String code = codeNow(user.getId());
        int racers = 5;
        List<String> challenges = new ArrayList<>();
        for (int i = 0; i < racers; i++) {
            challenges.add(login(user).get("challenge_id").asText());
        }
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(racers);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (String challenge : challenges) {
                results.add(pool.submit(() -> {
                    start.await();
                    return verify(challenge, code).statusCode();
                }));
            }
            start.countDown();
            int winners = 0;
            for (Future<Integer> result : results) {
                winners += result.get() == 200 ? 1 : 0;
            }
            assertThat(winners).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void turningTheSecondFactorOnIsReportedOnTheAuditTopicWithoutSecrets() {
        User user = newUser();
        totp.setup(user.getId(), PASSWORD);
        // A secret that no code has proven is not a second factor yet.
        assertThat(countOutboxEvents(user.getId(), "TOTP_ENABLED", AUDIT_TOPIC)).isZero();

        List<String> codes = totp.confirm(user.getId(), codeNow(user.getId()));

        assertThat(countOutboxEvents(user.getId(), "TOTP_ENABLED", AUDIT_TOPIC)).isEqualTo(1);
        assertThat(countOutboxEvents(user.getId(), "TOTP_ENABLED", USERS_TOPIC)).isZero();
        var event = findOutboxEvent(user.getId(), "TOTP_ENABLED", AUDIT_TOPIC);
        JsonNode payload = outboxPayload(event);
        assertThat(payload.get("user_id").asText()).isEqualTo(user.getId().toString());
        assertThat(Instant.parse(payload.get("occurred_at").asText())).isEqualTo(clock.instant());
        // Exact field set: neither the secret nor a recovery code can ride along.
        assertThat(payload.fieldNames()).toIterable().containsExactlyInAnyOrder("user_id", "occurred_at");
        assertThat(outboxEnvelope(event).toString()).doesNotContain(codes);
    }

    @Test
    void turningTheSecondFactorOffIsReportedOnTheAuditTopic() {
        Enrolled enrolled = userWithTotp();
        UUID id = enrolled.user().getId();

        totp.disable(id, PASSWORD, codeNow(id));

        assertThat(countOutboxEvents(id, "TOTP_DISABLED", AUDIT_TOPIC)).isEqualTo(1);
        JsonNode payload = outboxPayload(findOutboxEvent(id, "TOTP_DISABLED", AUDIT_TOPIC));
        assertThat(payload.get("user_id").asText()).isEqualTo(id.toString());
        assertThat(payload.fieldNames()).toIterable().containsExactlyInAnyOrder("user_id", "occurred_at");
    }

    @Test
    void replacingTheRecoveryCodesIsReportedAndNeitherTheOldNorTheNewOnesAreInIt() {
        Enrolled enrolled = userWithTotp();
        UUID id = enrolled.user().getId();

        List<String> fresh = totp.regenerateRecoveryCodes(id, codeNow(id));

        assertThat(countOutboxEvents(id, "TOTP_RECOVERY_CODES_REGENERATED", AUDIT_TOPIC)).isEqualTo(1);
        var event = findOutboxEvent(id, "TOTP_RECOVERY_CODES_REGENERATED", AUDIT_TOPIC);
        assertThat(outboxPayload(event).fieldNames()).toIterable()
                .containsExactlyInAnyOrder("user_id", "occurred_at");
        assertThat(outboxEnvelope(event).toString())
                .doesNotContain(fresh).doesNotContain(enrolled.recoveryCodes());
    }

    @Test
    void aRejectedConfirmReportsNothing() {
        User user = newUser();
        totp.setup(user.getId(), PASSWORD);

        assertThatThrownBy(() -> totp.confirm(user.getId(), "000000")).isInstanceOf(ApiException.class);

        assertThat(countOutboxEvents(user.getId(), "TOTP_ENABLED")).isZero();
    }
}
