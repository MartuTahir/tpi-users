package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AccessHistoryPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LoginHistory;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocator;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LoginHistoryRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** HU #4068 - the read path, with no database. */
class LoginHistoryServiceReadTest {

    LoginHistoryRepository repo = mock(LoginHistoryRepository.class);
    GeoLocator geo = mock(GeoLocator.class);
    /** Runs the write inline so the read test does not need a real pool. */
    Executor inline = Runnable::run;
    LoginHistoryService service = new LoginHistoryService(repo, geo, inline);

    @Test
    void an_empty_history_returns_an_empty_page() {
        UUID userId = UUID.randomUUID();
        when(repo.findByUserIdAndDeletedAtIsNull(any(), any()))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 10), 0));

        AccessHistoryPageResponse page = service.getMyHistory(userId, 0, 10);

        assertThat(page.content()).isEmpty();
        assertThat(page.totalElements()).isZero();
        assertThat(page.totalPages()).isZero();
    }

    @Test
    void entity_fields_are_mapped_to_the_dto() {
        UUID userId = UUID.randomUUID();
        Instant at = Instant.parse("2026-01-01T10:15:30Z");
        LoginHistory row = LoginHistory.create(userId, at, "203.0.113.7", "Firefox", "AR", "Córdoba");
        when(repo.findByUserIdAndDeletedAtIsNull(any(), any()))
                .thenReturn(new PageImpl<>(List.of(row), PageRequest.of(0, 10), 1));

        AccessHistoryPageResponse page = service.getMyHistory(userId, 0, 10);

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
        assertThatThrownBy(() -> service.getMyHistory(UUID.randomUUID(), -1, 10))
                .isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.getType()).isEqualTo(ErrorTypes.VALIDATION));
    }

    @Test
    void a_zero_page_size_is_rejected() {
        assertThatThrownBy(() -> service.getMyHistory(UUID.randomUUID(), 0, 0))
                .isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.getType()).isEqualTo(ErrorTypes.VALIDATION));
    }

    @Test
    void a_page_size_over_100_is_rejected() {
        assertThatThrownBy(() -> service.getMyHistory(UUID.randomUUID(), 0, 101))
                .isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.getType()).isEqualTo(ErrorTypes.VALIDATION));
    }

    @Test
    void a_page_beyond_the_last_page_is_rejected() {
        UUID userId = UUID.randomUUID();
        when(repo.findByUserIdAndDeletedAtIsNull(any(), any()))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(5, 10), 30));

        assertThatThrownBy(() -> service.getMyHistory(userId, 5, 10))
                .isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.getType()).isEqualTo(ErrorTypes.VALIDATION));
    }

    @Test
    void an_offset_that_overflows_integer_is_rejected() {
        assertThatThrownBy(() -> service.getMyHistory(UUID.randomUUID(), Integer.MAX_VALUE, 100))
                .isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.getType()).isEqualTo(ErrorTypes.VALIDATION));
    }
}
