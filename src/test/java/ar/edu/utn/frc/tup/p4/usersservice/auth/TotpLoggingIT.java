package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.UserTotpRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.SecretCipher;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.TotpGenerator;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Non-negotiable 7: no secret, code or key may reach a log, whether the
 * request succeeds or fails. RANDOM_PORT so the real request filters run.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TotpLoggingIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "validpassword1";
    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort int port;
    @Value("${users.totp.encryption-key}") String encryptionKey;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired UserTotpRepository totps;
    @Autowired SecretCipher cipher;

    /** What renders our objects in a log: Spring MVC and this application. */
    private static final List<String> VERBOSE = List.of("org.springframework.web",
            "org.springframework.http", "ar.edu.utn.frc.tup.p4.usersservice");

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final java.util.Map<String, Level> previousLevels = new java.util.HashMap<>();
    private Logger root;

    @BeforeEach
    void captureLogs() {
        root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        // Tomcat's wire trace is the container's, not ours, so it stays at its
        // configured level. The loggers that print our request and response
        // objects are turned all the way up.
        for (String name : VERBOSE) {
            Logger logger = (Logger) LoggerFactory.getLogger(name);
            previousLevels.put(name, logger.getLevel());
            logger.setLevel(Level.ALL);
        }
        appender.start();
        root.addAppender(appender);
    }

    @AfterEach
    void releaseLogs() {
        root.detachAppender(appender);
        appender.stop();
        previousLevels.forEach((name, level) -> ((Logger) LoggerFactory.getLogger(name)).setLevel(level));
    }

    private User newUser() {
        User user = User.create("Ana", "Perez", "log" + UUID.randomUUID() + "@utn.edu.ar",
                encoder.encode(PASSWORD), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return users.saveAndFlush(user);
    }

    private HttpResponse<String> send(String method, String path, User user, String body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .header("X-Principal-Type", "user")
                .header("X-User-Id", user.getId().toString())
                .header("X-User-Roles", "STUDENT")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        return CLIENT.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> publicPost(String path, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private String everythingLogged() {
        List<String> lines = new ArrayList<>();
        for (ILoggingEvent event : new ArrayList<>(appender.list)) {
            lines.add(event.getFormattedMessage());
            lines.add(String.valueOf(event.getMDCPropertyMap()));
            IThrowableProxy thrown = event.getThrowableProxy();
            if (thrown != null) {
                lines.add(ThrowableProxyUtil.asString(thrown));
            }
        }
        return String.join("\n", lines);
    }

    @Test
    void nothingSensitiveIsLoggedAcrossTheWholeLifecycle() throws Exception {
        User user = newUser();

        JsonNode setup = JSON.readTree(send("POST", "/api/users/me/totp/setup", user, "{\"password\":\"" + PASSWORD + "\"}").body());
        String secret = setup.get("secret").asText();
        String uri = setup.get("otpauth_uri").asText();
        byte[] raw = cipher.decrypt(user.getId(),
                totps.findByUserIdAndDisabledAtIsNull(user.getId()).orElseThrow().sealed());
        String goodCode = TotpGenerator.code(raw, TotpGenerator.step(java.time.Instant.now()));

        send("POST", "/api/users/me/totp/confirm", user, "{\"code\":\"654321\"}");
        HttpResponse<String> confirmed = send("POST", "/api/users/me/totp/confirm", user,
                "{\"code\":\"" + goodCode + "\"}");
        JsonNode recovery = JSON.readTree(confirmed.body()).get("recovery_codes");
        // A recovery code typed at the login travels through the public verify.
        String challenge = JSON.readTree(publicPost("/api/users/public/platform/login",
                "{\"email\":\"" + user.getEmail() + "\",\"password\":\"" + PASSWORD + "\"}").body())
                .get("challenge_id").asText();
        publicPost("/api/users/public/platform/2fa/verify",
                "{\"challenge_id\":\"" + challenge + "\",\"code\":\"" + recovery.get(1).asText() + "\"}");
        send("DELETE", "/api/users/me/totp", user,
                "{\"password\":\"" + PASSWORD + "\",\"code\":\"" + recovery.get(0).asText() + "\"}");

        String logged = everythingLogged();
        assertThat(logged).as("the logger captured something").isNotBlank();
        assertThat(logged)
                .doesNotContain(secret)
                .doesNotContain(uri)
                .doesNotContain(encryptionKey)
                .doesNotContain(PASSWORD);
        // Six digits can appear inside any long number, so look for them next to a field name.
        assertThat(logged).doesNotContainPattern("(?i)code\\W{1,4}" + goodCode);
        recovery.forEach(code -> assertThat(logged).doesNotContain(code.asText()));
    }
}
