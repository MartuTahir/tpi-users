package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.TestOtpSpy;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AuthService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocation;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocator;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

/**
 * HU #4076 - a login from a new device or place writes an
 * {@code EMAIL_NEW_DEVICE_LOGIN} mail-request to the outbox, against a real
 * MySQL (Testcontainers). The geo lookup is mocked so the place is deterministic
 * and the test does not need the .mmdb file. The alert switch is ON so the
 * assertions cover the real notifications wire and its actual payload shape.
 */
@Import(TestOtpSpy.Config.class)
@TestPropertySource(properties = "users.login-history.alerts-enabled=true")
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
    @MockitoSpyBean TokenStore tokenStore;
    @MockitoSpyBean OutboxRepository outbox;

    private User activeUser(String email) {
        User user = User.create("Ana", "Perez", email, encoder.encode(PASSWORD), Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return users.saveAndFlush(user);
    }

    private void login(String email, String ip, String agent) {
        var challenge = auth.login(email, PASSWORD);
        auth.verifyTwoFactor(challenge.challengeId(), otpSpy.lastCode(), new ClientContext(ip, agent));
    }

    private JsonNode variables(OutboxEvent event) {
        return outboxPayload(event).get("variables");
    }

    @Test
    void a_first_login_records_history_and_publishes_nothing() {
        User user = activeUser("ndl-first" + SUF);
        when(geo.locate(HOME_IP)).thenReturn(new GeoLocation("AR", "Córdoba"));

        login("ndl-first" + SUF, HOME_IP, BROWSER);

        assertThat(history.findByUserIdAndDeletedAtIsNull(user.getId())).hasSize(1);
        assertThat(countOutboxEvents(user.getId(), "EMAIL_NEW_DEVICE_LOGIN")).isZero();
    }

    @Test
    void a_second_login_from_the_same_device_and_place_publishes_nothing() {
        User user = activeUser("ndl-same" + SUF);
        when(geo.locate(HOME_IP)).thenReturn(new GeoLocation("AR", "Córdoba"));

        login("ndl-same" + SUF, HOME_IP, BROWSER);
        login("ndl-same" + SUF, HOME_IP, BROWSER);

        assertThat(history.findByUserIdAndDeletedAtIsNull(user.getId())).hasSize(2);
        assertThat(countOutboxEvents(user.getId(), "EMAIL_NEW_DEVICE_LOGIN")).isZero();
    }

    @Test
    void a_login_from_a_new_device_publishes() {
        User user = activeUser("ndl-device" + SUF);
        when(geo.locate(HOME_IP)).thenReturn(new GeoLocation("AR", "Córdoba"));

        login("ndl-device" + SUF, HOME_IP, BROWSER);
        login("ndl-device" + SUF, HOME_IP, OTHER_BROWSER);

        assertThat(countOutboxEvents(user.getId(), "EMAIL_NEW_DEVICE_LOGIN")).isEqualTo(1);
        OutboxEvent event = findOutboxEvent(user.getId(), "EMAIL_NEW_DEVICE_LOGIN");
        assertThat(outboxEnvelope(event).get("event_type").asText()).isEqualTo("EMAIL_NEW_DEVICE_LOGIN");
        assertThat(outboxEnvelope(event).get("event_version").asInt()).isEqualTo(1);
        assertThat(outboxPayload(event).get("to").asText()).isEqualTo(user.getEmail());
        JsonNode variables = variables(event);
        assertThat(variables.get("firstNames").asText()).isEqualTo("Ana");
        assertThat(variables.get("dispositivo").asText()).contains("Chrome");
        assertThat(variables.get("ubicacion").asText()).isEqualTo("AR, Córdoba");
    }

    @Test
    void a_login_from_a_new_place_publishes() {
        User user = activeUser("ndl-place" + SUF);
        when(geo.locate(HOME_IP)).thenReturn(new GeoLocation("AR", "Córdoba"));
        when(geo.locate(ELSEWHERE_IP)).thenReturn(new GeoLocation("US", "New York"));

        login("ndl-place" + SUF, HOME_IP, BROWSER);
        login("ndl-place" + SUF, ELSEWHERE_IP, BROWSER);

        assertThat(countOutboxEvents(user.getId(), "EMAIL_NEW_DEVICE_LOGIN")).isEqualTo(1);
        OutboxEvent event = findOutboxEvent(user.getId(), "EMAIL_NEW_DEVICE_LOGIN");
        assertThat(outboxPayload(event).get("to").asText()).isEqualTo(user.getEmail());
        assertThat(variables(event).get("ubicacion").asText()).isEqualTo("US, New York");
    }

    @Test
    void a_login_without_a_known_ip_publishes_nothing() {
        User user = activeUser("ndl-noip" + SUF);

        var challenge = auth.login("ndl-noip" + SUF, PASSWORD);
        auth.verifyTwoFactor(challenge.challengeId(), otpSpy.lastCode());

        assertThat(history.findByUserIdAndDeletedAtIsNull(user.getId())).isEmpty();
        assertThat(countOutboxEvents(user.getId(), "EMAIL_NEW_DEVICE_LOGIN")).isZero();
    }

    @Test
    void a_failed_token_issuance_leaves_neither_history_nor_event() {
        User user = activeUser("ndl-atomic" + SUF);
        when(geo.locate(HOME_IP)).thenReturn(new GeoLocation("AR", "Córdoba"));

        login("ndl-atomic" + SUF, HOME_IP, BROWSER);
        assertThat(history.findByUserIdAndDeletedAtIsNull(user.getId())).hasSize(1);

        doThrow(new IllegalStateException("redis down"))
                .when(tokenStore).saveSession(eq(user.getId()), any(TokenStore.SessionData.class), any());
        try {
            var challenge2 = auth.login("ndl-atomic" + SUF, PASSWORD);
            assertThatThrownBy(() -> auth.verifyTwoFactor(
                    challenge2.challengeId(), otpSpy.lastCode(),
                    new ClientContext(HOME_IP, OTHER_BROWSER)))
                    .isInstanceOf(IllegalStateException.class);

            assertThat(history.findByUserIdAndDeletedAtIsNull(user.getId())).hasSize(1);
            assertThat(countOutboxEvents(user.getId(), "EMAIL_NEW_DEVICE_LOGIN")).isZero();
        } finally {
            Mockito.reset(tokenStore);
        }
    }

    @Test
    void an_unknown_place_does_not_alert_on_same_device_and_publishes_empty_location_on_new_device() {
        User user = activeUser("ndl-unknown-place" + SUF);
        when(geo.locate(HOME_IP)).thenReturn(GeoLocation.UNKNOWN);

        login("ndl-unknown-place" + SUF, HOME_IP, BROWSER);
        login("ndl-unknown-place" + SUF, HOME_IP, BROWSER);
        assertThat(countOutboxEvents(user.getId(), "EMAIL_NEW_DEVICE_LOGIN")).isZero();

        login("ndl-unknown-place" + SUF, HOME_IP, OTHER_BROWSER);
        assertThat(countOutboxEvents(user.getId(), "EMAIL_NEW_DEVICE_LOGIN")).isEqualTo(1);
        OutboxEvent event = findOutboxEvent(user.getId(), "EMAIL_NEW_DEVICE_LOGIN");
        assertThat(variables(event).get("ubicacion").asText()).isEqualTo("");
        assertThat(variables(event).get("dispositivo").asText()).contains("Chrome");
    }

    @Test
    void a_null_city_counts_as_known_within_the_same_country() {
        User user = activeUser("ndl-nullcity" + SUF);
        when(geo.locate(HOME_IP)).thenReturn(new GeoLocation("AR", "Córdoba"));
        when(geo.locate(ELSEWHERE_IP)).thenReturn(new GeoLocation("AR", null));

        login("ndl-nullcity" + SUF, HOME_IP, BROWSER);
        login("ndl-nullcity" + SUF, ELSEWHERE_IP, BROWSER);

        assertThat(countOutboxEvents(user.getId(), "EMAIL_NEW_DEVICE_LOGIN")).isZero();
    }

    @Test
    void a_legacy_row_outside_the_retention_window_does_not_count_as_history() {
        User user = activeUser("ndl-retention" + SUF);
        when(geo.locate(HOME_IP)).thenReturn(new GeoLocation("AR", "Córdoba"));
        Instant old = Instant.now().minus(Duration.ofDays(35));
        history.saveAndFlush(LoginHistory.create(user.getId(), old, HOME_IP, BROWSER, "AR", "Córdoba"));

        // The only row is older than the 30-day window: this login is a silent
        // baseline, so the same device does not alert…
        login("ndl-retention" + SUF, HOME_IP, BROWSER);
        assertThat(countOutboxEvents(user.getId(), "EMAIL_NEW_DEVICE_LOGIN")).isZero();

        // …and a device last seen outside the window is not known either.
        login("ndl-retention" + SUF, HOME_IP, OTHER_BROWSER);
        assertThat(countOutboxEvents(user.getId(), "EMAIL_NEW_DEVICE_LOGIN")).isEqualTo(1);
    }

    @Test
    void a_failed_outbox_write_does_not_fail_the_login() {
        User user = activeUser("ndl-outbox" + SUF);
        when(geo.locate(HOME_IP)).thenReturn(new GeoLocation("AR", "Córdoba"));

        login("ndl-outbox" + SUF, HOME_IP, BROWSER);
        assertThat(history.findByUserIdAndDeletedAtIsNull(user.getId())).hasSize(1);

        // The 2FA email of the second challenge is written during login(), so the
        // outbox failure simulates only the NEW_DEVICE_LOGIN write inside the
        // post-commit work. Best-effort: the login succeeds; the whole
        // post-commit transaction rolls back, so the device is not recorded
        // and the next login from it can retry the alert.
        var challenge2 = auth.login("ndl-outbox" + SUF, PASSWORD);
        doThrow(new IllegalStateException("simulated outbox failure"))
                .when(outbox).save(any(OutboxEvent.class));
        try {
            var tokens = auth.verifyTwoFactor(
                    challenge2.challengeId(), otpSpy.lastCode(),
                    new ClientContext(HOME_IP, OTHER_BROWSER));

            assertThat(tokens.accessToken()).isNotBlank();
            assertThat(history.findByUserIdAndDeletedAtIsNull(user.getId())).hasSize(1);
            assertThat(countOutboxEvents(user.getId(), "EMAIL_NEW_DEVICE_LOGIN")).isZero();
        } finally {
            Mockito.reset(outbox);
        }
    }
}