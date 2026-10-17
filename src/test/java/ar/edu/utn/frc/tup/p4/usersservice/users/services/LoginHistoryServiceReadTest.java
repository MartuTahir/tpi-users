package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.LoginHistoryProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AccessHistoryPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OwnAccessHistoryPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocator;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** HU #4068 - the read path, with no database. */
class LoginHistoryServiceReadTest {

    static final LoginHistoryProperties PROPERTIES =
            new LoginHistoryProperties(Duration.ofDays(30), Duration.ofHours(24), 1000, true, false);

    LoginHistoryRepository repo = mock(LoginHistoryRepository.class);
    GeoLocator geo = mock(GeoLocator.class);
    UserRepository users = mock(UserRepository.class);
    NotificationEventPublisher notifications = mock(NotificationEventPublisher.class);
    PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    LoginHistoryService service = new LoginHistoryService(repo, geo, users, notifications, PROPERTIES, transactions);

    @Test
    void an_empty_history_returns_an_empty_page() {
        UUID userId = UUID.randomUUID();
        when(repo.findByUserIdAndDeletedAtIsNull(any(), any()))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 10), 0));

        AccessHistoryPageResponse page = service.getHistory(userId, 0, 10);

        assertThat(page.content()).isEmpty();
        assertThat(page.totalElements()).isZero();
        assertThat(page.totalPages()).isZero();
        assertThat(page.retentionDays()).isEqualTo(30);
    }

    @Test
    void entity_fields_are_mapped_to_the_dto() {
        UUID userId = UUID.randomUUID();
        Instant at = Instant.parse("2026-01-01T10:15:30Z");
        LoginHistory row = LoginHistory.create(userId, at, "203.0.113.7", "Firefox", "AR", "Córdoba");
        when(repo.findByUserIdAndDeletedAtIsNull(any(), any()))
                .thenReturn(new PageImpl<>(List.of(row), PageRequest.of(0, 10), 1));

        AccessHistoryPageResponse page = service.getHistory(userId, 0, 10);

        assertThat(page.content()).singleElement().satisfies(entry -> {
            assertThat(entry.loggedInAt()).isEqualTo(at);
            assertThat(entry.ipAddress()).isEqualTo("203.0.113.7");
            assertThat(entry.userAgent()).isEqualTo("Firefox");
            assertThat(entry.country()).isEqualTo("AR");
            assertThat(entry.city()).isEqualTo("Córdoba");
        });
    }

    @Test
    void a_negative_page_is_rejected() {
        assertThatThrownBy(() -> service.getHistory(UUID.randomUUID(), -1, 10))
                .isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.getType()).isEqualTo(ErrorTypes.VALIDATION));
    }

    @Test
    void a_zero_page_size_is_rejected() {
        assertThatThrownBy(() -> service.getHistory(UUID.randomUUID(), 0, 0))
                .isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.getType()).isEqualTo(ErrorTypes.VALIDATION));
    }

    @Test
    void a_page_size_over_100_is_rejected() {
        assertThatThrownBy(() -> service.getHistory(UUID.randomUUID(), 0, 101))
                .isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.getType()).isEqualTo(ErrorTypes.VALIDATION));
    }

    @Test
    void a_page_beyond_the_last_page_is_rejected() {
        UUID userId = UUID.randomUUID();
        when(repo.findByUserIdAndDeletedAtIsNull(any(), any()))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(5, 10), 30));

        assertThatThrownBy(() -> service.getHistory(userId, 5, 10))
                .isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.getType()).isEqualTo(ErrorTypes.VALIDATION));
    }

    @Test
    void an_offset_that_overflows_integer_is_rejected() {
        assertThatThrownBy(() -> service.getHistory(UUID.randomUUID(), Integer.MAX_VALUE, 100))
                .isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.getType()).isEqualTo(ErrorTypes.VALIDATION));
    }

    @Test
    void getHistoryOf_rejects_an_unknown_user() {
        UUID id = UUID.randomUUID();
        when(users.findByIdAndDeletedAtIsNull(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getHistoryOf(id, 0, 10))
                .isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.getType()).isEqualTo(ErrorTypes.ROUTE_NOT_FOUND));
    }

    @Test
    void own_history_carries_no_ip_address_even_in_its_json() throws Exception {
        UUID userId = UUID.randomUUID();
        User ownUser = User.create("Ana", "Perez", "own@utn.edu.ar", "$2a$12$h", Role.STUDENT, "v1");
        when(users.findByIdAndDeletedAtIsNull(userId)).thenReturn(Optional.of(ownUser));
        when(users.findByOrganizationIdAndIdAndDeletedAtIsNull(null, userId)).thenReturn(Optional.of(ownUser));
        Instant at = Instant.parse("2026-01-01T10:15:30Z");
        LoginHistory row = LoginHistory.create(userId, at, "203.0.113.7", "Firefox", "AR", "Córdoba");
        when(repo.findByUserIdAndDeletedAtIsNull(any(), any()))
                .thenReturn(new PageImpl<>(List.of(row), PageRequest.of(0, 10), 1));

        OwnAccessHistoryPageResponse page = service.getOwnHistory(userId, 0, 10);

        assertThat(page.content()).singleElement().satisfies(entry -> {
            assertThat(entry.loggedInAt()).isEqualTo(at);
            assertThat(entry.userAgent()).isEqualTo("Firefox");
            assertThat(entry.country()).isEqualTo("AR");
            assertThat(entry.city()).isEqualTo("Córdoba");
        });
        assertThat(page.retentionDays()).isEqualTo(30);
        String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(page);
        assertThat(json).doesNotContain("ip_address").doesNotContain("ipAddress").doesNotContain("203.0.113.7")
                .contains("logged_in_at", "user_agent", "total_elements", "total_pages", "retention_days");
    }

    @Test
    void own_history_validates_paging_like_the_admin_one() {
        assertThatThrownBy(() -> service.getOwnHistory(UUID.randomUUID(), -1, 10))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.getOwnHistory(UUID.randomUUID(), 0, 101))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void getHistoryOf_returns_the_page_when_the_user_exists() {
        UUID id = UUID.randomUUID();
        User existing = User.create("Ana", "Perez", "owner@utn.edu.ar", "$2a$12$h", Role.STUDENT, "v1");
        when(users.findByIdAndDeletedAtIsNull(id)).thenReturn(Optional.of(existing));
        when(users.findByOrganizationIdAndIdAndDeletedAtIsNull(null, id)).thenReturn(Optional.of(existing));
        when(repo.findByUserIdAndDeletedAtIsNull(any(), any()))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 10), 0));

        AccessHistoryPageResponse page = service.getHistoryOf(id, 0, 10);

        assertThat(page.content()).isEmpty();
        assertThat(page.totalElements()).isZero();
    }
}
