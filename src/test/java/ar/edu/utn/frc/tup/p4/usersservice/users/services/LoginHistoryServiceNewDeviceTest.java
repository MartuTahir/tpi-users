package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.NewDeviceLoginPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocation;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocator;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * HU #4076 - the new-device/new-place rule, with no database. The rule decides
 * whether a login publishes {@code NEW_DEVICE_LOGIN}: on the device, on the
 * place, or on both, never on noise.
 */
class LoginHistoryServiceNewDeviceTest {

    private static final String IP = "203.0.113.7";
    private static final String AGENT = "Mozilla/5.0 Firefox/130.0";

    LoginHistoryRepository repo = mock(LoginHistoryRepository.class);
    GeoLocator geo = mock(GeoLocator.class);
    UserRepository users = mock(UserRepository.class);
    AccountEventPublisher events = mock(AccountEventPublisher.class);
    KafkaTopicsProperties topics = new KafkaTopicsProperties("users-events", "notifications-events",
            "identity-audit-events", "courses-events");
    /** No async write is exercised here, but the service still needs an executor. */
    Executor inline = Runnable::run;
    LoginHistoryService service = new LoginHistoryService(repo, geo, inline, users, events, topics);

    private static LoginHistory previous(String userAgent, String country, String city) {
        String browser = ar.edu.utn.frc.tup.p4.usersservice.users.services.UserAgentNormalizer.getBrowserFamily(userAgent);
        String os = ar.edu.utn.frc.tup.p4.usersservice.users.services.UserAgentNormalizer.getOsFamily(userAgent);
        return LoginHistory.create(UUID.randomUUID(), Instant.now(), IP, userAgent, country, city, browser, os);
    }

    private void historyOf(List<LoginHistory> rows) {
        when(repo.existsByUserIdAndDeletedAtIsNull(any(UUID.class))).thenReturn(!rows.isEmpty());
        when(repo.existsByUserIdAndBrowserFamilyAndOsFamilyAndDeletedAtIsNull(any(), any(), any())).thenAnswer(inv -> {
            String b = inv.getArgument(1);
            String o = inv.getArgument(2);
            return rows.stream().anyMatch(r -> r.getBrowserFamily().equals(b) && r.getOsFamily().equals(o));
        });
        when(repo.existsByUserIdAndCountryAndCityAndDeletedAtIsNull(any(), any(), any())).thenAnswer(inv -> {
            String c = inv.getArgument(1);
            String cy = inv.getArgument(2);
            return rows.stream().anyMatch(r -> java.util.Objects.equals(r.getCountry(), c) && java.util.Objects.equals(r.getCity(), cy));
        });
    }

    private NewDeviceLoginPayload publishedPayload() {
        ArgumentCaptor<NewDeviceLoginPayload> payload = ArgumentCaptor.forClass(NewDeviceLoginPayload.class);
        verify(events).publish(eq(topics.usersEvents()), anyString(), eq("NEW_DEVICE_LOGIN"), anyInt(),
                eq("user"), any(UUID.class), payload.capture());
        return payload.getValue();
    }

    @Test
    void a_first_login_publishes_nothing() {
        UUID userId = UUID.randomUUID();
        historyOf(List.of());
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Cordoba"));

        service.recordAndPublishIfNew(userId, new ClientContext(IP, AGENT));

        verify(events, never()).publish(anyString(), anyString(), anyString(), anyInt(),
                anyString(), any(UUID.class), any());
    }

    @Test
    void an_unknown_location_does_not_crash_and_publishes_with_unknown_country() {
        UUID userId = UUID.randomUUID();
        historyOf(List.of(
            // We have history, so this is NOT the first login
            LoginHistory.create(userId, java.time.Instant.now(), "1.1.1.1", "OtherAgent", "OtherBrowser", "OtherOS", "AR", "Cordoba")
        ));
        // geo.locate returns null when location is unknown
        when(geo.locate(IP)).thenReturn(null);

        service.recordAndPublishIfNew(userId, new ClientContext(IP, AGENT));

        NewDeviceLoginPayload payload = publishedPayload();
        assertThat(payload.country()).isEqualTo("Unknown");
        assertThat(payload.city()).isEqualTo("Unknown");
    }

    @Test
    void the_same_device_and_place_publishes_nothing() {
        UUID userId = UUID.randomUUID();
        historyOf(List.of(previous(AGENT, "AR", "Córdoba")));
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Córdoba"));

        service.recordAndPublishIfNew(userId, new ClientContext(IP, AGENT));

        verify(events, never()).publish(anyString(), anyString(), anyString(), anyInt(),
                anyString(), any(UUID.class), any());
    }

    @Test
    void a_new_device_publishes_even_when_the_place_is_known() {
        UUID userId = UUID.randomUUID();
        historyOf(List.of(previous(AGENT, "AR", "Córdoba")));
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Córdoba"));

        service.recordAndPublishIfNew(userId, new ClientContext(IP, "Chrome/140"));

        assertThat(publishedPayload().userAgent()).isEqualTo("Chrome/140");
    }

    @Test
    void a_new_place_publishes_even_when_the_device_is_known() {
        UUID userId = UUID.randomUUID();
        historyOf(List.of(previous(AGENT, "AR", "Córdoba")));
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Rosario"));

        service.recordAndPublishIfNew(userId, new ClientContext(IP, AGENT));

        assertThat(publishedPayload().city()).isEqualTo("Rosario");
    }

    @Test
    void a_login_without_a_client_or_ip_publishes_nothing() {
        service.recordAndPublishIfNew(UUID.randomUUID(), null);
        service.recordAndPublishIfNew(UUID.randomUUID(), ClientContext.NONE);

        verify(events, never()).publish(anyString(), anyString(), anyString(), anyInt(),
                anyString(), any(UUID.class), any());
    }

    @Test
    void a_missing_user_agent_is_not_a_new_device_signal() {
        UUID userId = UUID.randomUUID();
        historyOf(List.of(previous(AGENT, "AR", "Córdoba")));
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Córdoba"));

        service.recordAndPublishIfNew(userId, new ClientContext(IP, null));

        verify(events, never()).publish(anyString(), anyString(), anyString(), anyInt(),
                anyString(), any(UUID.class), any());
    }

    @Test
    void an_unknown_place_falls_back_to_the_device() {
        UUID userId = UUID.randomUUID();
        historyOf(List.of(previous(AGENT, "Unknown", "Unknown")));
        when(geo.locate(IP)).thenReturn(GeoLocation.UNKNOWN);

        service.recordAndPublishIfNew(userId, new ClientContext(IP, AGENT));

        // Same device, place unknown: nothing new to tell anyone.
        verify(events, never()).publish(anyString(), anyString(), anyString(), anyInt(),
                anyString(), any(UUID.class), any());
    }

    @Test
    void a_new_device_publishes_even_with_an_unknown_place() {
        UUID userId = UUID.randomUUID();
        historyOf(List.of(previous(AGENT, "Unknown", "Unknown")));
        when(geo.locate(IP)).thenReturn(GeoLocation.UNKNOWN);

        service.recordAndPublishIfNew(userId, new ClientContext(IP, "Chrome/140"));

        assertThat(publishedPayload().userAgent()).isEqualTo("Chrome/140");
    }

    @Test
    void an_oversized_user_agent_is_truncated_before_comparing() {
        UUID userId = UUID.randomUUID();
        String oversized = "x".repeat(2000);
        historyOf(List.of(previous(oversized, "AR", "Córdoba")));
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Córdoba"));

        service.recordAndPublishIfNew(userId, new ClientContext(IP, oversized));

        // The stored row was cut to the column size; the candidate must be cut
        // the same way, or every login would read as a new device.
        verify(events, never()).publish(anyString(), anyString(), anyString(), anyInt(),
                anyString(), any(UUID.class), any());
    }
}



