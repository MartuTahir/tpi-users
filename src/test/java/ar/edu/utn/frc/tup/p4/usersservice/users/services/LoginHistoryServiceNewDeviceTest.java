package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.LoginHistoryProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocation;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocator;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** HU #4076 - the new-device alert decision, with no database. */
class LoginHistoryServiceNewDeviceTest {

    static final LoginHistoryProperties PROPERTIES =
            new LoginHistoryProperties(Duration.ofDays(30), Duration.ofHours(24), 1000, true, true);

    private static final String IP = "203.0.113.7";
    private static final String AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Firefox/130.0";

    LoginHistoryRepository repo = mock(LoginHistoryRepository.class);
    GeoLocator geo = mock(GeoLocator.class);
    UserRepository users = mock(UserRepository.class);
    NotificationEventPublisher notifications = mock(NotificationEventPublisher.class);

    LoginHistoryService service;
    PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);

    @BeforeEach
    void setUp() {
        service = new LoginHistoryService(repo, geo, users, notifications, PROPERTIES, transactions);
        User user = mock(User.class);
        when(user.getEmail()).thenReturn("test@test.com");
        when(user.getFirstNames()).thenReturn("Ana");
        when(users.findByIdAndDeletedAtIsNull(any(UUID.class))).thenReturn(Optional.of(user));
    }

    private void known(UUID userId, boolean hasHistory, boolean sameDevice, boolean samePlace) {
        when(repo.existsByUserIdAndDeletedAtIsNull(eq(userId), any())).thenReturn(hasHistory);
        when(repo.existsByUserIdAndDevice(eq(userId), any(), any(), any())).thenReturn(sameDevice);
        when(repo.existsByUserIdAndPlace(eq(userId), any(), any(), any())).thenReturn(samePlace);
    }

    private Map<String, Object> publishedVariables() {
        ArgumentCaptor<Map<String, Object>> variables = ArgumentCaptor.forClass(Map.class);
        verify(notifications).send(eq(EmailType.NEW_DEVICE_LOGIN), any(UUID.class), anyString(), variables.capture());
        return variables.getValue();
    }

    @Test
    void a_first_login_publishes_nothing() {
        UUID userId = UUID.randomUUID();
        known(userId, false, false, false);
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Cordoba"));

        service.recordLoginHistory(userId, new ClientContext(IP, AGENT), LoginAlertPolicy.NOTIFY_IF_NEW);

        verify(notifications, never()).send(any(), any(), any(), any());
    }

    @Test
    void a_null_geo_location_does_not_crash_and_keeps_null_country_and_city() {
        UUID userId = UUID.randomUUID();
        known(userId, true, true, false);
        when(geo.locate(IP)).thenReturn(null);

        service.recordLoginHistory(userId, new ClientContext(IP, AGENT), LoginAlertPolicy.NOTIFY_IF_NEW);

        // A null place is "unknown", so the place check never fires an alert.
        verify(notifications, never()).send(any(), any(), any(), any());

        ArgumentCaptor<LoginHistory> saved = ArgumentCaptor.forClass(LoginHistory.class);
        verify(repo).save(saved.capture());
        assertThat(saved.getValue().getCountry()).isNull();
        assertThat(saved.getValue().getCity()).isNull();
    }

    @Test
    void the_same_device_and_place_publishes_nothing() {
        UUID userId = UUID.randomUUID();
        known(userId, true, true, true);
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Cordoba"));

        service.recordLoginHistory(userId, new ClientContext(IP, AGENT), LoginAlertPolicy.NOTIFY_IF_NEW);

        verify(notifications, never()).send(any(), any(), any(), any());
    }

    @Test
    void a_new_device_publishes_even_when_the_place_is_known() {
        UUID userId = UUID.randomUUID();
        known(userId, true, false, true);
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Cordoba"));

        service.recordLoginHistory(userId, new ClientContext(IP, "Mozilla/5.0 (Windows NT 10.0) Chrome/140.0"),
                LoginAlertPolicy.NOTIFY_IF_NEW);

        assertThat((String) publishedVariables().get("dispositivo")).contains("Chrome");
    }

    @Test
    void a_new_place_publishes_even_when_the_device_is_known() {
        UUID userId = UUID.randomUUID();
        known(userId, true, true, false);
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Rosario"));

        service.recordLoginHistory(userId, new ClientContext(IP, AGENT), LoginAlertPolicy.NOTIFY_IF_NEW);

        assertThat((String) publishedVariables().get("ubicacion")).contains("Rosario");
    }

    @Test
    void a_login_without_a_client_or_ip_publishes_nothing() {
        service.recordLoginHistory(UUID.randomUUID(), null, LoginAlertPolicy.NOTIFY_IF_NEW);
        service.recordLoginHistory(UUID.randomUUID(), ClientContext.NONE, LoginAlertPolicy.NOTIFY_IF_NEW);

        verify(notifications, never()).send(any(), any(), any(), any());
    }

    @Test
    void a_disabled_alert_switch_never_publishes() {
        LoginHistoryService silent = new LoginHistoryService(repo, geo, users, notifications,
                new LoginHistoryProperties(Duration.ofDays(30), Duration.ofHours(24), 1000, true, false), transactions);
        UUID userId = UUID.randomUUID();
        known(userId, true, false, false);
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Cordoba"));

        silent.recordLoginHistory(userId, new ClientContext(IP, "Mozilla/5.0 (Windows NT 10.0) Chrome/140.0"),
                LoginAlertPolicy.NOTIFY_IF_NEW);

        verify(notifications, never()).send(any(), any(), any(), any());
        // The device/place check is skipped entirely when alerts are off.
        verify(repo, never()).existsByUserIdAndDeletedAtIsNull(any(), any());
    }

    @Test
    void an_unrecognized_user_agent_counts_as_a_new_device() {
        UUID userId = UUID.randomUUID();
        known(userId, true, true, true);
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Cordoba"));

        service.recordLoginHistory(userId, new ClientContext(IP, "curl/8.7.1"), LoginAlertPolicy.NOTIFY_IF_NEW);

        Map<String, Object> payload = publishedVariables();
        assertThat((String) payload.get("dispositivo")).isEqualTo("Dispositivo desconocido");
    }

    @Test
    void concurrent_logins_from_same_new_device_might_publish_twice() {
        UUID userId = UUID.randomUUID();
        known(userId, true, false, false);
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Cordoba"));

        service.recordLoginHistory(userId, new ClientContext(IP, "Mozilla/5.0 (Windows NT 10.0) Chrome/140.0"),
                LoginAlertPolicy.NOTIFY_IF_NEW);
        service.recordLoginHistory(userId, new ClientContext(IP, "Mozilla/5.0 (Windows NT 10.0) Chrome/140.0"),
                LoginAlertPolicy.NOTIFY_IF_NEW);

        verify(notifications, times(2)).send(eq(EmailType.NEW_DEVICE_LOGIN), eq(userId), eq("test@test.com"), any());
    }

    @Test
    void a_notification_failure_does_not_fail_the_login() {
        UUID userId = UUID.randomUUID();
        known(userId, true, false, true);
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Cordoba"));
        doThrow(new IllegalStateException("outbox down")).when(notifications)
                .send(eq(EmailType.NEW_DEVICE_LOGIN), any(UUID.class), anyString(), any());

        assertThatCode(() -> service.recordLoginHistory(
                userId, new ClientContext(IP, "Mozilla/5.0 (Windows NT 10.0) Chrome/140.0"),
                LoginAlertPolicy.NOTIFY_IF_NEW)).doesNotThrowAnyException();

        verify(repo).save(any(LoginHistory.class));
    }
}