package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AdminStatsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AdminStatsResponse.ActiveUsers;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserStatsRepository;
import org.junit.jupiter.api.Test;
import org.springframework.util.LinkedMultiValueMap;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The withheld-rate rule of the stats endpoint, with the database mocked. */
class AdminStatsServiceTest {

    private final UserStatsRepository counts = mock(UserStatsRepository.class);
    private final AdminStatsService service = new AdminStatsService(mock(ReviewerAuthorization.class), counts,
            Clock.fixed(Instant.parse("2026-10-24T12:00:00Z"), ZoneOffset.UTC));

    private AdminStatsResponse withActiveAccounts(long active, long enrolled) {
        when(counts.countByRole()).thenReturn(Map.of("STUDENT", active));
        when(counts.countByStatus()).thenReturn(Map.of("ACTIVE", active));
        when(counts.countSignupsByWeek(any(), any())).thenReturn(Map.of());
        when(counts.countActiveWindows(any(), any(), any())).thenReturn(new ActiveUsers(0, 0, 0));
        when(counts.countActiveWithSecondFactor()).thenReturn(enrolled);
        return service.stats(UUID.randomUUID(), new LinkedMultiValueMap<>());
    }

    @Test
    void with_no_active_accounts_the_rate_is_withheld() {
        AdminStatsResponse response = withActiveAccounts(0, 0);

        assertThat(response.twoFactorEnabledPct()).isNull();
        assertThat(response.twoFactorStatus()).isEqualTo("INSUFFICIENT_SAMPLE");
        assertThat(response.status()).isEqualTo("NO_DATA");
    }

    @Test
    void with_a_single_active_account_the_rate_is_withheld_and_never_queried() {
        AdminStatsResponse response = withActiveAccounts(1, 1);

        assertThat(response.twoFactorEnabledPct()).isNull();
        assertThat(response.twoFactorStatus()).isEqualTo("INSUFFICIENT_SAMPLE");
        verify(counts, org.mockito.Mockito.never()).countActiveWithSecondFactor();
    }

    @Test
    void just_below_the_minimum_the_rate_is_withheld() {
        AdminStatsResponse response = withActiveAccounts(AdminStatsService.MIN_SAMPLE - 1, 3);

        assertThat(response.twoFactorEnabledPct()).isNull();
        assertThat(response.twoFactorStatus()).isEqualTo("INSUFFICIENT_SAMPLE");
    }

    @Test
    void at_the_minimum_the_rate_is_published_with_one_decimal() {
        AdminStatsResponse response = withActiveAccounts(AdminStatsService.MIN_SAMPLE, 3);

        assertThat(response.twoFactorEnabledPct()).isEqualTo(30.0);
        assertThat(response.twoFactorStatus()).isNull();
    }

    @Test
    void the_rate_is_rounded_to_one_decimal() {
        AdminStatsResponse response = withActiveAccounts(3 * AdminStatsService.MIN_SAMPLE, 7);

        // 7 of 30 is 23.333...
        assertThat(response.twoFactorEnabledPct()).isEqualTo(23.3);
    }

    @Test
    void pending_course_and_pending_email_are_one_status_and_deactivated_is_disabled() {
        when(counts.countByRole()).thenReturn(Map.of());
        when(counts.countByStatus()).thenReturn(Map.of(
                "ACTIVE", 20L, "PENDING_EMAIL", 4L, "PENDING_COURSE", 5L, "DEACTIVATED", 2L));
        when(counts.countSignupsByWeek(any(), any())).thenReturn(Map.of());
        when(counts.countActiveWindows(any(), any(), any())).thenReturn(new ActiveUsers(0, 0, 0));
        when(counts.countActiveWithSecondFactor()).thenReturn(0L);

        AdminStatsResponse response = service.stats(UUID.randomUUID(), new LinkedMultiValueMap<>());

        assertThat(response.users().byStatus())
                .containsEntry("ACTIVE", 20L).containsEntry("PENDING_ACTIVATION", 9L).containsEntry("DISABLED", 2L);
        assertThat(response.users().total()).isEqualTo(31L);
    }
}
