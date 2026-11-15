package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AdminStatsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AdminStatsResponse.ActiveUsers;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AdminStatsResponse.SignupBucket;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AdminStatsResponse.UserCounts;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.QueryParameters;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.QueryParameters.DateRange;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserStatsRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.MultiValueMap;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Aggregate user statistics for the global dashboard.
 * "Active" means at least one successful login in the window. A window cannot
 * reach back further than the login history retention (older logins are purged).
 * A person of an organization sees the totals of that organization only; only a
 * platform account holding {@code platform.user-stats.read} sees every organization.
 */
@Service
@Transactional(readOnly = true)
@SuppressWarnings("PMD.CommentSize")
public class AdminStatsService {
    /** Default signup range when {@code from} is absent. */
    private static final Duration DEFAULT_RANGE = Duration.ofDays(84);
    /** Longest signup range a client may ask for. */
    private static final Duration MAX_RANGE = Duration.ofDays(366);
    /** Daily window. */
    private static final Duration DAY = Duration.ofHours(24);
    /** Weekly window. */
    private static final Duration WEEK = Duration.ofDays(7);
    /** Monthly window. */
    private static final Duration MONTH = Duration.ofDays(30);
    /** Below this many ACTIVE accounts a rate could identify a person. */
    static final long MIN_SAMPLE = 10;
    /** Status reported next to a withheld rate. */
    static final String INSUFFICIENT_SAMPLE = "INSUFFICIENT_SAMPLE";
    /** Percentage scale. */
    private static final double PERCENT = 100.0;
    /** Rounding factor for one decimal place. */
    private static final double TENTH = 10.0;

    /** Effective permissions and organization of the caller. */
    private final EffectivePermissionService permissions;
    /** Aggregate queries. */
    private final UserStatsRepository counts;
    /** Application clock. */
    private final Clock clock;

    /**
     * @param effectivePermissionService effective permissions and organization of the caller
     * @param statsRepository aggregate queries
     * @param utcClock application clock
     */
    public AdminStatsService(EffectivePermissionService effectivePermissionService, UserStatsRepository statsRepository,
                             Clock utcClock) {
        permissions = effectivePermissionService;
        counts = statsRepository;
        clock = utcClock;
    }

    /**
     * @param actor the caller
     * @param organizationId trusted gateway organization of the request, null in the platform namespace
     * @param parameters optional {@code from} (inclusive), {@code to} (exclusive), UTC
     * @return counts only, never people
     */
    public AdminStatsResponse stats(UUID actor, UUID organizationId, MultiValueMap<String, String> parameters) {
        return totals(scope(actor, organizationId), parameters);
    }

    /**
     * The totals of every organization, for the platform route only: an organization session is denied
     * whatever it holds, and never falls back to the totals of its own organization.
     *
     * @param actor the caller
     * @param parameters optional {@code from} (inclusive), {@code to} (exclusive), UTC
     * @return counts only, never people
     */
    public AdminStatsResponse platformStats(UUID actor, MultiValueMap<String, String> parameters) {
        EffectivePermissionService.Snapshot snapshot = permissions.snapshot(actor)
                .orElseThrow(ApiException::accessDenied);
        if (snapshot.organizationId() != null
                || !snapshot.permissions().contains(UsersPermissions.PLATFORM_USER_STATS_READ)) {
            throw ApiException.accessDenied();
        }
        return totals(null, parameters);
    }

    private AdminStatsResponse totals(UUID scope, MultiValueMap<String, String> parameters) {
        Instant now = clock.instant();
        DateRange range = new QueryParameters(parameters, Set.of("from", "to")).range("from", "to");
        Instant to = range.to() != null ? range.to() : now;
        Instant from = range.from() != null ? range.from() : to.minus(DEFAULT_RANGE);
        if (!from.isBefore(to)) {
            throw ApiException.validation("Invalid date range.");
        }
        if (Duration.between(from, to).compareTo(MAX_RANGE) > 0) {
            throw ApiException.validation("The date range cannot exceed 366 days.");
        }

        Map<String, Long> byRole = withAllKeys(Role.values(), counts.countByRole(scope));
        Map<String, Long> byStatus = publicStatuses(counts.countByStatus(scope));
        long total = byStatus.values().stream().mapToLong(Long::longValue).sum();
        var signups = counts.countSignupsByWeek(from, to, scope).entrySet().stream()
                .map(e -> new SignupBucket(e.getKey(), e.getValue())).toList();
        ActiveUsers active = counts.countActiveWindows(now.minus(DAY), now.minus(WEEK), now.minus(MONTH), scope);

        long activeAccounts = byStatus.get("ACTIVE");
        boolean enoughSample = activeAccounts >= MIN_SAMPLE;
        Double twoFactorPct = enoughSample
                ? Math.round(counts.countActiveWithSecondFactor(scope) * PERCENT / activeAccounts * TENTH) / TENTH
                : null;
        return new AdminStatsResponse(now, total == 0 ? "NO_DATA" : null, new UserCounts(total, byRole, byStatus),
                signups, active, twoFactorPct, enoughSample ? null : INSUFFICIENT_SAMPLE);
    }

    // The organization whose totals the caller may read; null means every organization, which only a platform
    // account with the platform code gets. A person asking under another organization than their own gets the
    // 404 of the other organization-scoped reads, never a total of it.
    private UUID scope(UUID actor, UUID organizationId) {
        EffectivePermissionService.Snapshot snapshot = permissions.snapshot(actor)
                .orElseThrow(ApiException::accessDenied);
        if (snapshot.organizationId() == null && organizationId == null
                && snapshot.permissions().contains(UsersPermissions.PLATFORM_USER_STATS_READ)) {
            return null;
        }
        if (!snapshot.permissions().contains(UsersPermissions.STATS_READ)) {
            throw ApiException.accessDenied();
        }
        if (organizationId == null || !organizationId.equals(snapshot.organizationId())) {
            throw ApiException.routeNotFound();
        }
        return organizationId;
    }

    // Maps the internal account states to the names the dashboard contract uses.
    private static Map<String, Long> publicStatuses(Map<String, Long> counted) {
        Map<String, Long> result = new LinkedHashMap<>();
        result.put("ACTIVE", counted.getOrDefault(AccountStatus.ACTIVE.name(), 0L));
        result.put("PENDING_ACTIVATION", counted.getOrDefault(AccountStatus.PENDING_EMAIL.name(), 0L)
                + counted.getOrDefault(AccountStatus.PENDING_COURSE.name(), 0L));
        result.put("DISABLED", counted.getOrDefault(AccountStatus.DEACTIVATED.name(), 0L));
        return result;
    }

    private static Map<String, Long> withAllKeys(Enum<?>[] values, Map<String, Long> counted) {
        Map<String, Long> result = new LinkedHashMap<>();
        for (Enum<?> value : values) {
            result.put(value.name(), counted.getOrDefault(value.name(), 0L));
        }
        return result;
    }
}
