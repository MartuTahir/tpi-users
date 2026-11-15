package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AdminStatsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AdminStatsResponse.ActiveUsers;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService.Snapshot;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserStatsRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.util.LinkedMultiValueMap;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The withheld-rate rule and the organization scope of the stats endpoint, with the database mocked. */
class AdminStatsServiceTest {

    private static final UUID ORGANIZATION = UUID.randomUUID();
    private static final UUID ACTOR = UUID.randomUUID();

    private final UserStatsRepository counts = mock(UserStatsRepository.class);
    private final EffectivePermissionService permissions = mock(EffectivePermissionService.class);
    private final AdminStatsService service = new AdminStatsService(permissions, counts,
            Clock.fixed(Instant.parse("2026-10-24T12:00:00Z"), ZoneOffset.UTC));

    private void holding(UUID organizationId, String... codes) {
        when(permissions.snapshot(ACTOR))
                .thenReturn(Optional.of(new Snapshot(ACTOR, organizationId, 1, Set.of(codes))));
    }

    private void emptyCounts() {
        when(counts.countByRole(any())).thenReturn(Map.of());
        when(counts.countByStatus(any())).thenReturn(Map.of());
        when(counts.countSignupsByWeek(any(), any(), any())).thenReturn(Map.of());
        when(counts.countActiveWindows(any(), any(), any(), any())).thenReturn(new ActiveUsers(0, 0, 0));
    }

    private AdminStatsResponse withActiveAccounts(long active, long enrolled) {
        holding(ORGANIZATION, UsersPermissions.STATS_READ);
        when(counts.countByRole(ORGANIZATION)).thenReturn(Map.of("STUDENT", active));
        when(counts.countByStatus(ORGANIZATION)).thenReturn(Map.of("ACTIVE", active));
        when(counts.countSignupsByWeek(any(), any(), eq(ORGANIZATION))).thenReturn(Map.of());
        when(counts.countActiveWindows(any(), any(), any(), eq(ORGANIZATION))).thenReturn(new ActiveUsers(0, 0, 0));
        when(counts.countActiveWithSecondFactor(ORGANIZATION)).thenReturn(enrolled);
        return service.stats(ACTOR, ORGANIZATION, new LinkedMultiValueMap<>());
    }

    @Test
    void an_organization_reader_counts_only_its_organization() {
        withActiveAccounts(3, 0);

        verify(counts).countByRole(ORGANIZATION);
        verify(counts).countByStatus(ORGANIZATION);
        verify(counts).countSignupsByWeek(any(), any(), eq(ORGANIZATION));
        verify(counts).countActiveWindows(any(), any(), any(), eq(ORGANIZATION));
    }

    @Test
    void the_platform_code_in_the_platform_namespace_counts_every_organization() {
        holding(null, UsersPermissions.PLATFORM_USER_STATS_READ);
        emptyCounts();

        service.stats(ACTOR, null, new LinkedMultiValueMap<>());

        verify(counts).countByRole(isNull());
        verify(counts).countActiveWindows(any(), any(), any(), isNull());
    }

    @Test
    void the_platform_route_counts_every_organization_for_a_platform_account_with_the_code() {
        holding(null, UsersPermissions.PLATFORM_USER_STATS_READ);
        emptyCounts();

        service.platformStats(ACTOR, new LinkedMultiValueMap<>());

        verify(counts).countByRole(isNull());
        verify(counts).countActiveWindows(any(), any(), any(), isNull());
        verify(permissions, org.mockito.Mockito.times(1)).snapshot(ACTOR);
    }

    @Test
    void the_platform_route_denies_an_organization_session_whatever_it_holds() {
        holding(ORGANIZATION, UsersPermissions.STATS_READ, UsersPermissions.PLATFORM_USER_STATS_READ);

        assertThatThrownBy(() -> service.platformStats(ACTOR, new LinkedMultiValueMap<>()))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        verify(counts, org.mockito.Mockito.never()).countByRole(any());
    }

    @Test
    void the_platform_route_denies_a_platform_account_without_the_code() {
        holding(null, UsersPermissions.STATS_READ);

        assertThatThrownBy(() -> service.platformStats(ACTOR, new LinkedMultiValueMap<>()))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        verify(counts, org.mockito.Mockito.never()).countByRole(any());
    }

    @Test
    void an_organization_reader_under_another_organization_gets_not_found() {
        holding(ORGANIZATION, UsersPermissions.STATS_READ);

        assertThatThrownBy(() -> service.stats(ACTOR, UUID.randomUUID(), new LinkedMultiValueMap<>()))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> service.stats(ACTOR, null, new LinkedMultiValueMap<>()))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        verify(counts, org.mockito.Mockito.never()).countByRole(any());
    }

    @Test
    void without_the_code_the_caller_is_denied() {
        holding(ORGANIZATION, UsersPermissions.USERS_READ, UsersPermissions.PLATFORM_USER_STATS_READ);

        assertThatThrownBy(() -> service.stats(ACTOR, ORGANIZATION, new LinkedMultiValueMap<>()))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        when(permissions.snapshot(ACTOR)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.stats(ACTOR, ORGANIZATION, new LinkedMultiValueMap<>()))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        verify(counts, org.mockito.Mockito.never()).countByRole(any());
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
        verify(counts, org.mockito.Mockito.never()).countActiveWithSecondFactor(any());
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
        holding(ORGANIZATION, UsersPermissions.STATS_READ);
        emptyCounts();
        when(counts.countByStatus(ORGANIZATION)).thenReturn(Map.of(
                "ACTIVE", 20L, "PENDING_EMAIL", 4L, "PENDING_COURSE", 5L, "DEACTIVATED", 2L));
        when(counts.countActiveWithSecondFactor(ORGANIZATION)).thenReturn(0L);

        AdminStatsResponse response = service.stats(ACTOR, ORGANIZATION, new LinkedMultiValueMap<>());

        assertThat(response.users().byStatus())
                .containsEntry("ACTIVE", 20L).containsEntry("PENDING_ACTIVATION", 9L).containsEntry("DISABLED", 2L);
        assertThat(response.users().total()).isEqualTo(31L);
    }
}
