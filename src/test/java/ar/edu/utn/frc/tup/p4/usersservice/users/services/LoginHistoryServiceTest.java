package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocation;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocator;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** HU #4068 - the write path, with no database. */
class LoginHistoryServiceTest {

    private static final String IP = "203.0.113.7";

    LoginHistoryRepository repo = mock(LoginHistoryRepository.class);
    GeoLocator geo = mock(GeoLocator.class);
    UserRepository users = mock(UserRepository.class);
    AccountEventPublisher events = mock(AccountEventPublisher.class);
    KafkaTopicsProperties topics = new KafkaTopicsProperties("users-events", "notifications-events",
            "identity-audit-events", "courses-events");
    /** Runs the write inline so the test can assert on it. */
    Executor inline = Runnable::run;
    LoginHistoryService service = new LoginHistoryService(repo, geo, inline, users, events, topics);

    @Test
    void a_login_is_saved_with_the_ip_user_agent_and_derived_place() {
        UUID userId = UUID.randomUUID();
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Córdoba"));

        service.recordAsync(userId, new ClientContext(IP, "Firefox"));

        ArgumentCaptor<LoginHistory> saved = ArgumentCaptor.forClass(LoginHistory.class);
        verify(repo).save(saved.capture());
        assertThat(saved.getValue().getUserId()).isEqualTo(userId);
        assertThat(saved.getValue().getIpAddress()).isEqualTo(IP);
        assertThat(saved.getValue().getUserAgent()).isEqualTo("Firefox");
        assertThat(saved.getValue().getCountry()).isEqualTo("AR");
        assertThat(saved.getValue().getCity()).isEqualTo("Córdoba");
    }

    @Test
    void an_oversized_user_agent_is_cut_instead_of_failing_the_insert() {
        when(geo.locate(IP)).thenReturn(GeoLocation.UNKNOWN);

        service.recordAsync(UUID.randomUUID(), new ClientContext(IP, "x".repeat(2000)));

        ArgumentCaptor<LoginHistory> saved = ArgumentCaptor.forClass(LoginHistory.class);
        verify(repo).save(saved.capture());
        assertThat(saved.getValue().getUserAgent()).hasSize(LoginHistory.USER_AGENT_MAX_LENGTH);
    }

    @Test
    void a_login_without_an_ip_is_skipped() {
        service.recordAsync(UUID.randomUUID(), ClientContext.NONE);
        service.recordAsync(UUID.randomUUID(), null);

        verify(repo, never()).save(any());
    }

    @Test
    void a_failing_write_never_reaches_the_caller() {
        when(geo.locate(IP)).thenReturn(GeoLocation.UNKNOWN);
        doThrow(new IllegalStateException("db down")).when(repo).save(any());

        assertThatCode(() -> service.recordAsync(UUID.randomUUID(), new ClientContext(IP, "Firefox")))
                .doesNotThrowAnyException();
    }

    @Test
    void a_saturated_queue_drops_the_row_without_failing_the_login() {
        Executor full = task -> {
            throw new RejectedExecutionException("queue full");
        };
        LoginHistoryService saturated = new LoginHistoryService(repo, geo, full, users, events, topics);

        assertThatCode(() -> saturated.recordAsync(UUID.randomUUID(), new ClientContext(IP, "Firefox")))
                .doesNotThrowAnyException();

        verify(repo, never()).save(any());
    }
}
