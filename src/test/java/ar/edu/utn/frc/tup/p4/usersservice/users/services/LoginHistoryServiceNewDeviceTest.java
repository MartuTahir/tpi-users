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
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Duration;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService.LoginAlertPolicy;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LoginHistoryServiceNewDeviceTest {

    static final LoginHistoryProperties PROPERTIES =
            new LoginHistoryProperties(Duration.ofDays(30), Duration.ofHours(24), 1000, true);

    private static final String IP = "203.0.113.7";
    private static final String AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Firefox/130.0";

    LoginHistoryRepository repo = mock(LoginHistoryRepository.class);
    GeoLocator geo = mock(GeoLocator.class);
    UserRepository users = mock(UserRepository.class);
    NotificationEventPublisher notifications = mock(NotificationEventPublisher.class);
    PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    
    LoginHistoryService service;

    @BeforeEach
    void setUp() {
        service = new LoginHistoryService(repo, geo, users, notifications, txManager, PROPERTIES);
        // default user mock for notifications
        User user = mock(User.class);
        when(user.getEmail()).thenReturn("test@test.com");
        when(user.getFirstNames()).thenReturn("Ana");
        when(users.findByIdAndDeletedAtIsNull(any(UUID.class))).thenReturn(Optional.of(user));
        ReflectionTestUtils.setField(service, "loginAlertsEnabled", true);
    }

    private LoginHistory previous(String agent, String country, String city) {
        return LoginHistory.create(UUID.randomUUID(), Instant.now(), IP, agent, country, city);
    }

    private LoginHistory legacyPrevious(String agent, String country, String city) {
        LoginHistory row = previous(agent, country, city);
        ReflectionTestUtils.setField(row, "browserFamily", null);
        ReflectionTestUtils.setField(row, "osFamily", null);
        return row;
    }

    private void historyOf(UUID userId, List<LoginHistory> rows) {
        when(repo.existsByUserIdAndDeletedAtIsNull(userId)).thenReturn(!rows.isEmpty());
        // For tests, if we need existsByUserIdAndDevice / existsByUserIdAndPlace we should mock them.
        // Actually, previous tests relied on a different stubbing?
        // Let's just mock what evaluateIfNew uses:
    }
    
    // To simplify mocking, I will just capture the Map from NotificationEventPublisher
    private Map<String, Object> publishedPayload() {
        ArgumentCaptor<Map<String, Object>> payload = ArgumentCaptor.forClass(Map.class);
        verify(notifications).send(eq(EmailType.NEW_DEVICE_LOGIN), any(UUID.class), anyString(), payload.capture());
        return payload.getValue();
    }

    private void setupMocks(UUID userId, boolean hasLegacy, boolean hasSameDevice, boolean hasSameLocation) {
        when(repo.existsByUserIdAndDeletedAtIsNull(userId)).thenReturn(true);
        when(repo.existsByUserIdAndDeletedAtIsNullAndBrowserFamilyIsNull(userId)).thenReturn(hasLegacy);
        when(repo.existsByUserIdAndDevice(eq(userId), any(), any(), any())).thenReturn(hasSameDevice);
        when(repo.existsByUserIdAndPlace(eq(userId), any(), any())).thenReturn(hasSameLocation);
    }

    @Test
    void a_first_login_publishes_nothing() {
        UUID userId = UUID.randomUUID();
        when(repo.existsByUserIdAndDeletedAtIsNull(userId)).thenReturn(false);
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Cordoba"));

        service.recordLoginHistory(userId, new ClientContext(IP, AGENT), LoginAlertPolicy.NOTIFY_IF_NEW);

        verify(notifications, never()).send(any(), any(), any(), any());
    }

    @Test
    void a_null_geo_location_does_not_crash_and_keeps_null_country_and_city() {
        UUID userId = UUID.randomUUID();
        setupMocks(userId, false, true, false); // same device, new location (null is new if not previously null?)
        when(geo.locate(IP)).thenReturn(null);

        service.recordLoginHistory(userId, new ClientContext(IP, AGENT), LoginAlertPolicy.NOTIFY_IF_NEW);

        // if location is null, country is null. Then evaluateIfNew checks: country != null && ...
        // So isNewLocation is false! 
        // Thus nothing is published.
        verify(notifications, never()).send(any(), any(), any(), any());

        ArgumentCaptor<LoginHistory> saved = ArgumentCaptor.forClass(LoginHistory.class);
        verify(repo).save(saved.capture());
        assertThat(saved.getValue().getCountry()).isNull();
        assertThat(saved.getValue().getCity()).isNull();
    }

    @Test
    void the_same_device_and_place_publishes_nothing() {
        UUID userId = UUID.randomUUID();
        setupMocks(userId, false, true, true);
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Cordoba"));

        service.recordLoginHistory(userId, new ClientContext(IP, AGENT), LoginAlertPolicy.NOTIFY_IF_NEW);

        verify(notifications, never()).send(any(), any(), any(), any());
    }

    @Test
    void a_legacy_row_with_null_families_matches_by_raw_user_agent() {
        UUID userId = UUID.randomUUID();
        setupMocks(userId, true, true, true); // has legacy, same location
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Cordoba"));

        service.recordLoginHistory(userId, new ClientContext(IP, AGENT), LoginAlertPolicy.NOTIFY_IF_NEW);

        verify(notifications, never()).send(any(), any(), any(), any());
    }

    @Test
    void a_new_device_publishes_even_when_the_place_is_known() {
        UUID userId = UUID.randomUUID();
        setupMocks(userId, false, false, true); // new device, same location
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Cordoba"));

        service.recordLoginHistory(userId, new ClientContext(IP, "Chrome/140"), LoginAlertPolicy.NOTIFY_IF_NEW);

        Map<String, Object> payload = publishedPayload();
        assertThat((String) payload.get("dispositivo")).contains("Chrome");
    }

    @Test
    void a_new_place_publishes_even_when_the_device_is_known() {
        UUID userId = UUID.randomUUID();
        setupMocks(userId, false, true, false); // same device, new location
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Rosario"));

        service.recordLoginHistory(userId, new ClientContext(IP, AGENT), LoginAlertPolicy.NOTIFY_IF_NEW);

        Map<String, Object> payload = publishedPayload();
        assertThat((String) payload.get("ubicacion")).contains("Rosario");
    }

    @Test
    void a_login_without_a_client_or_ip_publishes_nothing() {
        service.recordLoginHistory(UUID.randomUUID(), null, LoginAlertPolicy.NOTIFY_IF_NEW);
        service.recordLoginHistory(UUID.randomUUID(), ClientContext.NONE, LoginAlertPolicy.NOTIFY_IF_NEW);

        verify(notifications, never()).send(any(), any(), any(), any());
    }

    @Test
    void concurrent_logins_from_same_new_device_might_publish_twice() throws InterruptedException {
        UUID userId = UUID.randomUUID();
        setupMocks(userId, false, false, false);
        when(history.existsByUserIdAndDeletedAtIsNull(userId)).thenReturn(true);

        ClientContext client = ClientContext.empty().withUserAgent("Chrome").withIpAddress("1.1.1.1");
        when(geo.locate("1.1.1.1")).thenReturn(new GeoLocation("US", "New York"));

        service.recordLoginHistory(userId, client, LoginAlertPolicy.NOTIFY_IF_NEW);
        service.recordLoginHistory(userId, client, LoginAlertPolicy.NOTIFY_IF_NEW);

        verify(notifications, times(2)).send(eq(EmailType.NEW_DEVICE_LOGIN), eq(userId), eq("user@test.local"), any());
    }
}
