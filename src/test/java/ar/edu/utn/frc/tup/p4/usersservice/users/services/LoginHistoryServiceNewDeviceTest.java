package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.LoginHistoryProperties;
import java.time.Duration;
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
import java.util.Objects;
import java.util.UUID;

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
    private static final String AGENT = "Mozilla/5.0 (X11; Linux x86_64) Firefox/130.0";

    LoginHistoryRepository repo = mock(LoginHistoryRepository.class);
    GeoLocator geo = mock(GeoLocator.class);
    UserRepository users = mock(UserRepository.class);
    AccountEventPublisher events = mock(AccountEventPublisher.class);
    LoginHistoryProperties PROPERTIES = new LoginHistoryProperties(Duration.ofDays(30), Duration.ofHours(24), 1000, true);
    KafkaTopicsProperties topics = new KafkaTopicsProperties("users-events", "notifications-events",
            "identity-audit-events", "courses-events");
    LoginHistoryService service = new LoginHistoryService(repo, geo, users, events, topics, PROPERTIES);

    private static LoginHistory previous(String userAgent, String country, String city) {
        return LoginHistory.create(UUID.randomUUID(), Instant.now(), IP, userAgent, country, city);
    }

    private static LoginHistory legacyPrevious(String userAgent, String country, String city) {
        LoginHistory row = LoginHistory.create(UUID.randomUUID(), Instant.now(), IP, userAgent, country, city);
        org.springframework.test.util.ReflectionTestUtils.setField(row, "browserFamily", null);
        org.springframework.test.util.ReflectionTestUtils.setField(row, "osFamily", null);
        return row;
    }

    private void historyOf(List<LoginHistory> rows) {
        when(repo.existsByUserIdAndDeletedAtIsNull(any(UUID.class))).thenReturn(!rows.isEmpty());
        when(repo.existsByUserIdAndDevice(any(), any(), any(), any())).thenAnswer(inv -> {
            String b = inv.getArgument(1);
            String o = inv.getArgument(2);
            String ua = inv.getArgument(3);
            return rows.stream().anyMatch(r ->
                    (Objects.equals(r.getBrowserFamily(), b) && Objects.equals(r.getOsFamily(), o))
                            || (r.getBrowserFamily() == null && Objects.equals(r.getUserAgent(), ua)));
        });
        when(repo.existsByUserIdAndPlace(any(), any(), any())).thenAnswer(inv -> {
            String c = inv.getArgument(1);
            String cy = inv.getArgument(2);
            return rows.stream().anyMatch(r ->
                    Objects.equals(r.getCountry(), c) && Objects.equals(r.getCity(), cy));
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
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "CÃ³rdoba"));

        service.recordAndPublishIfNew(userId, new ClientContext(IP, AGENT));

        verify(events, never()).publish(anyString(), anyString(), anyString(), anyInt(),
                anyString(), any(UUID.class), any());
    }

    @Test
    void a_null_geo_location_does_not_crash_and_keeps_null_country_and_city() {
        UUID userId = UUID.randomUUID();
        historyOf(List.of(previous("Mozilla/5.0 (Windows NT 10.0) Chrome/140.0", "AR", "CÃ³rdoba")));
        when(geo.locate(IP)).thenReturn(null);

        service.recordAndPublishIfNew(userId, new ClientContext(IP, AGENT));

        NewDeviceLoginPayload payload = publishedPayload();
        assertThat(payload.country()).isNull();
        assertThat(payload.city()).isNull();

        ArgumentCaptor<LoginHistory> saved = ArgumentCaptor.forClass(LoginHistory.class);
        verify(repo).save(saved.capture());
        assertThat(saved.getValue().getCountry()).isNull();
        assertThat(saved.getValue().getCity()).isNull();
    }

    @Test
    void the_same_device_and_place_publishes_nothing() {
        UUID userId = UUID.randomUUID();
        historyOf(List.of(previous(AGENT, "AR", "CÃ³rdoba")));
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "CÃ³rdoba"));

        service.recordAndPublishIfNew(userId, new ClientContext(IP, AGENT));

        verify(events, never()).publish(anyString(), anyString(), anyString(), anyInt(),
                anyString(), any(UUID.class), any());
    }

    @Test
    void a_minor_browser_update_on_the_same_os_publishes_nothing() {
        UUID userId = UUID.randomUUID();
        historyOf(List.of(previous(AGENT, "AR", "CÃ³rdoba")));
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "CÃ³rdoba"));

        service.recordAndPublishIfNew(userId,
                new ClientContext(IP, "Mozilla/5.0 (X11; Linux x86_64) Firefox/131.0"));

        verify(events, never()).publish(anyString(), anyString(), anyString(), anyInt(),
                anyString(), any(UUID.class), any());
    }

    @Test
    void a_legacy_row_with_null_families_matches_by_raw_user_agent() {
        UUID userId = UUID.randomUUID();
        historyOf(List.of(legacyPrevious(AGENT, "AR", "CÃ³rdoba")));
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "CÃ³rdoba"));

        service.recordAndPublishIfNew(userId, new ClientContext(IP, AGENT));

        verify(events, never()).publish(anyString(), anyString(), anyString(), anyInt(),
                anyString(), any(UUID.class), any());
    }

    @Test
    void a_legacy_row_with_null_families_publishes_when_user_agent_changes() {
        UUID userId = UUID.randomUUID();
        historyOf(List.of(legacyPrevious(AGENT, "AR", "CÃ³rdoba")));
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "CÃ³rdoba"));

        service.recordAndPublishIfNew(userId, new ClientContext(IP, "Chrome/140"));

        assertThat(publishedPayload().userAgent()).isEqualTo("Chrome/140");
    }

    @Test
    void a_new_device_publishes_even_when_the_place_is_known() {
        UUID userId = UUID.randomUUID();
        historyOf(List.of(previous(AGENT, "AR", "CÃ³rdoba")));
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "CÃ³rdoba"));

        service.recordAndPublishIfNew(userId, new ClientContext(IP, "Chrome/140"));

        assertThat(publishedPayload().userAgent()).isEqualTo("Chrome/140");
    }

    @Test
    void a_new_place_publishes_even_when_the_device_is_known() {
        UUID userId = UUID.randomUUID();
        historyOf(List.of(previous(AGENT, "AR", "CÃ³rdoba")));
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Rosario"));

        service.recordAndPublishIfNew(userId, new ClientContext(IP, AGENT));

        assertThat(publishedPayload().city()).isEqualTo("Rosario");
    }

    @Test
    void a_known_country_with_null_city_matches_previous_null_city() {
        UUID userId = UUID.randomUUID();
        historyOf(List.of(previous(AGENT, "AR", null)));
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", null));

        service.recordAndPublishIfNew(userId, new ClientContext(IP, AGENT));

        verify(events, never()).publish(anyString(), anyString(), anyString(), anyInt(),
                anyString(), any(UUID.class), any());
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
        historyOf(List.of(previous(AGENT, "AR", "CÃ³rdoba")));
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "CÃ³rdoba"));

        service.recordAndPublishIfNew(userId, new ClientContext(IP, null));

        verify(events, never()).publish(anyString(), anyString(), anyString(), anyInt(),
                anyString(), any(UUID.class), any());
    }

    @Test
    void an_unknown_place_falls_back_to_the_device() {
        UUID userId = UUID.randomUUID();
        historyOf(List.of(previous(AGENT, null, null)));
        when(geo.locate(IP)).thenReturn(GeoLocation.UNKNOWN);

        service.recordAndPublishIfNew(userId, new ClientContext(IP, AGENT));

        // Same device, place unknown: nothing new to tell anyone.
        verify(events, never()).publish(anyString(), anyString(), anyString(), anyInt(),
                anyString(), any(UUID.class), any());
    }

    @Test
    void a_new_device_publishes_even_with_an_unknown_place() {
        UUID userId = UUID.randomUUID();
        historyOf(List.of(previous(AGENT, null, null)));
        when(geo.locate(IP)).thenReturn(GeoLocation.UNKNOWN);

        service.recordAndPublishIfNew(userId, new ClientContext(IP, "Chrome/140"));

        NewDeviceLoginPayload payload = publishedPayload();
        assertThat(payload.userAgent()).isEqualTo("Chrome/140");
        assertThat(payload.country()).isNull();
        assertThat(payload.city()).isNull();
    }

    @Test
    void an_oversized_user_agent_is_truncated_before_comparing() {
        UUID userId = UUID.randomUUID();
        String oversized = "x".repeat(2000);
        historyOf(List.of(previous(oversized, "AR", "CÃ³rdoba")));
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "CÃ³rdoba"));

        service.recordAndPublishIfNew(userId, new ClientContext(IP, oversized));

        // The stored row was cut to the column size; the candidate must be cut
        // the same way, or every login would read as a new device.
        verify(events, never()).publish(anyString(), anyString(), anyString(), anyInt(),
                anyString(), any(UUID.class), any());
    }
}
