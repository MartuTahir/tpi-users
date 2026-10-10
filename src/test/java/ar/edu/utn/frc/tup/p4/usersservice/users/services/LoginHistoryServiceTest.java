package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.LoginHistoryProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocation;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocator;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionDefinition;

import java.time.Duration;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService.LoginAlertPolicy;
import java.util.UUID;
import java.util.Map;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;

/** HU #4068 - the write path, with no database. */
class LoginHistoryServiceTest {

    static final LoginHistoryProperties PROPERTIES =
            new LoginHistoryProperties(Duration.ofDays(30), Duration.ofHours(24), 1000, true);

    private static final String IP = "203.0.113.7";

    LoginHistoryRepository repo = mock(LoginHistoryRepository.class);
    GeoLocator geo = mock(GeoLocator.class);
    UserRepository users = mock(UserRepository.class);
    NotificationEventPublisher notifications = mock(NotificationEventPublisher.class);
    PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    
    LoginHistoryService service = new LoginHistoryService(repo, geo, users, notifications, txManager, PROPERTIES);

    @Test
    void a_login_is_saved_with_the_ip_user_agent_and_derived_place() {
        UUID userId = UUID.randomUUID();
        when(geo.locate(IP)).thenReturn(new GeoLocation("AR", "Cordoba"));

        service.recordLoginHistory(userId, new ClientContext(IP, "Firefox"), LoginAlertPolicy.RECORD_ONLY);

        ArgumentCaptor<LoginHistory> saved = ArgumentCaptor.forClass(LoginHistory.class);
        verify(repo).save(saved.capture());
        assertThat(saved.getValue().getUserId()).isEqualTo(userId);
        assertThat(saved.getValue().getIpAddress()).isEqualTo(IP);
        assertThat(saved.getValue().getUserAgent()).isEqualTo("Firefox");
        assertThat(saved.getValue().getCountry()).isEqualTo("AR");
        assertThat(saved.getValue().getCity()).isEqualTo("Cordoba");
    }

    @Test
    void an_oversized_user_agent_is_cut_instead_of_failing_the_insert() {
        when(geo.locate(IP)).thenReturn(GeoLocation.UNKNOWN);

        service.recordLoginHistory(UUID.randomUUID(), new ClientContext(IP, "x".repeat(2000)), LoginAlertPolicy.RECORD_ONLY);

        ArgumentCaptor<LoginHistory> saved = ArgumentCaptor.forClass(LoginHistory.class);
        verify(repo).save(saved.capture());
        assertThat(saved.getValue().getUserAgent()).hasSize(LoginHistory.USER_AGENT_MAX_LENGTH);
    }

    @Test
    void a_login_without_an_ip_is_skipped() {
        service.recordLoginHistory(UUID.randomUUID(), ClientContext.NONE, LoginAlertPolicy.RECORD_ONLY);
        service.recordLoginHistory(UUID.randomUUID(), null, LoginAlertPolicy.RECORD_ONLY);

        verify(repo, never()).save(any());
    }

    @Test
    void a_failing_write_never_reaches_the_caller() {
        when(geo.locate(IP)).thenReturn(GeoLocation.UNKNOWN);
        doThrow(new IllegalStateException("db down")).when(repo).save(any());

        assertThatCode(() -> service.recordLoginHistory(UUID.randomUUID(), new ClientContext(IP, "Firefox"), LoginAlertPolicy.RECORD_ONLY))
                .doesNotThrowAnyException();
    }
}
