package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.TestOtpSpy;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocation;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocator;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.when;

/**
 * HU #4076 - a login from a new device or place writes a {@code NEW_DEVICE_LOGIN}
 * event to the outbox, against a real MySQL (Testcontainers). The geo lookup is
 * mocked so the place is deterministic and the test does not need the .mmdb file.
 */
@Import(TestOtpSpy.Config.class)
class NewDeviceLoginIT extends AbstractIntegrationTest {

    private static final String SUF = "-" + UUID.randomUUID() + "@utn.edu.ar";
    private static final String PASSWORD = "validpassword1";
    private static final String HOME_IP = "203.0.113.7";
    private static final String ELSEWHERE_IP = "198.51.100.9";
    private static final String BROWSER = "Mozilla/5.0 (X11; Linux x86_64) Firefox/130.0";
    private static final String OTHER_BROWSER = "Mozilla/5.0 (Windows NT 10.0) Chrome/140.0";

    @Autowired UserRepository users;
    @Autowired LoginHistoryRepository history;
    @Autowired PasswordEncoder encoder;
    @Autowired AuthService auth;
    @Autowired TestOtpSpy otpSpy;
    @MockitoBean GeoLocator geo;

    private User activeUser(String email) {
        User user = User.create("Ana", "Perez", email, encoder.encode(PASSWORD), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return users.saveAndFlush(user);
    }

    private void login(String email, String ip, String agent) throws Exception {
        var challenge = auth.login(email, PASSWORD);
        auth.verifyTwoFactor(challenge.challengeId(), otpSpy.lastCode(), new ClientContext(ip, agent));
    }

    /**
     * The history row is written off the login thread; the next login judges it,
     * so the test has to wait for it before logging in again.
     */
    private void awaitHistory(UUID userId, int expected) {
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(history.findByUserIdAndDeletedAtIsNull(userId)).hasSize(expected));
    }

    @Test
    void a_first_login_publishes_new_device_login() throws Exception {
        User user = activeUser("ndl-first" + SUF);
        when(geo.locate(HOME_IP)).thenReturn(new GeoLocation("AR", "Córdoba"));

        login("ndl-first" + SUF, HOME_IP, BROWSER);

        OutboxEvent event = findOutboxEvent(user.getId(), "NEW_DEVICE_LOGIN");
        JsonNode payload = outboxPayload(event);
        assertThat(payload.get("userId").asText()).isEqualTo(user.getId().toString());
        assertThat(payload.get("userAgent").asText()).isEqualTo(BROWSER);
        assertThat(payload.get("country").asText()).isEqualTo("AR");
        assertThat(payload.get("city").asText()).isEqualTo("Córdoba");
        assertThat(outboxEnvelope(event).get("eventVersion").asInt()).isEqualTo(1);
    }

    @Test
    void a_second_login_from_the_same_device_and_place_publishes_nothing() throws Exception {
        User user = activeUser("ndl-same" + SUF);
        when(geo.locate(HOME_IP)).thenReturn(new GeoLocation("AR", "Córdoba"));

        login("ndl-same" + SUF, HOME_IP, BROWSER);
        awaitHistory(user.getId(), 1);
        login("ndl-same" + SUF, HOME_IP, BROWSER);

        assertThat(countOutboxEvents(user.getId(), "NEW_DEVICE_LOGIN")).isEqualTo(1);
    }

    @Test
    void a_login_from_a_new_device_publishes() throws Exception {
        User user = activeUser("ndl-device" + SUF);
        when(geo.locate(HOME_IP)).thenReturn(new GeoLocation("AR", "Córdoba"));

        login("ndl-device" + SUF, HOME_IP, BROWSER);
        awaitHistory(user.getId(), 1);
        login("ndl-device" + SUF, HOME_IP, OTHER_BROWSER);

        assertThat(countOutboxEvents(user.getId(), "NEW_DEVICE_LOGIN")).isEqualTo(2);
    }

    @Test
    void a_login_from_a_new_place_publishes() throws Exception {
        User user = activeUser("ndl-place" + SUF);
        when(geo.locate(HOME_IP)).thenReturn(new GeoLocation("AR", "Córdoba"));
        when(geo.locate(ELSEWHERE_IP)).thenReturn(new GeoLocation("US", "New York"));

        login("ndl-place" + SUF, HOME_IP, BROWSER);
        awaitHistory(user.getId(), 1);
        login("ndl-place" + SUF, ELSEWHERE_IP, BROWSER);

        assertThat(countOutboxEvents(user.getId(), "NEW_DEVICE_LOGIN")).isEqualTo(2);
    }

    @Test
    void a_login_without_a_known_ip_publishes_nothing() throws Exception {
        User user = activeUser("ndl-noip" + SUF);

        var challenge = auth.login("ndl-noip" + SUF, PASSWORD);
        auth.verifyTwoFactor(challenge.challengeId(), otpSpy.lastCode());

        Thread.sleep(500);
        assertThat(countOutboxEvents(user.getId(), "NEW_DEVICE_LOGIN")).isZero();
    }
}
