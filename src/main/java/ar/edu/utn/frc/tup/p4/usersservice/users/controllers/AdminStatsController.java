package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AdminStatsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.AdminStatsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Aggregate user statistics for the global dashboard. */
@RestController
@RequestMapping("${app.api.private-path}/admin/stats")
@Tag(name = "Admin stats")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
public class AdminStatsController {
    /** Aggregate reads. */
    private final AdminStatsService service;

    /** @param statsService aggregate reads */
    public AdminStatsController(AdminStatsService statsService) {
        service = statsService;
    }

    /**
     * @param principal authenticated caller and trusted organization scope
     * @param parameters optional {@code from} and {@code to}
     * @return counts only
     */
    @GetMapping
    @PreAuthorize("@usersAuthorization.allowed(authentication, 'users.stats.read')"
            + " or @usersAuthorization.allowed(authentication, 'platform.user-stats.read')")
    @Operation(summary = "Aggregate user statistics (users.stats.read)", description = """
            Counts only, never people or emails.
            Requires `users.stats.read` and counts only the caller's organization (the gateway's
            organization header); under another organization the answer is 404. A platform account with
            `platform.user-stats.read` in the platform namespace gets the totals of every organization.
            `users.by_status`: ACTIVE, PENDING_ACTIVATION (pending email or pending course) and
            DISABLED (deactivated accounts, which are also logically deleted). `total` is their sum.
            `users.by_role`: live accounts only, so it leaves out the DISABLED ones and can sum to less
            than `total`. Every value is present, zero included.
            Signups count every account created in the range, deactivated ones included.
            Activity and two-factor figures look at live accounts only.
            `signups`: accounts created per ISO week in [from, to); UTC timestamps, `to` exclusive,
            default is the last 12 weeks, at most 366 days; weeks with no signups are omitted.
            A week cut by `from` or `to` is reported by the signups inside the range, not as a full
            week, so edge weeks can look low. The default 84 days can touch 13 ISO week labels.
            `active_users`: distinct users with at least one successful login in the last 24 h, 7 d and 30 d.
            It counts every live account, pending ones included, while `by_status.ACTIVE` and the
            two-factor figure only use ACTIVE accounts, so a ratio of the two can exceed 100%.
            They come from the recorded login history, which is best effort: a login without a client IP
            is not recorded, so the figures can undercount. Logins are purged after the retention
            (30 days by default), so a window longer than the retention under-reports.
            `two_factor_enabled_pct`: share of ACTIVE accounts that enabled the authenticator app (optional
            per user, so this is app adoption, not the email code every login uses), one decimal. With fewer
            than 10 ACTIVE accounts it is withheld to protect individuals: the value is null and
            `two_factor_status` is INSUFFICIENT_SAMPLE. `status` is NO_DATA when there are no users at all.
            Invalid `from`/`to`, `from` not before `to`, or a range over 366 days return validation
            Problem Details (400).""")
    @Parameter(name = "from", in = ParameterIn.QUERY, description = """
            Inclusive start of the signups range, UTC (ends in Z). Default: 12 weeks before `to`.""",
            schema = @Schema(type = "string", format = "date-time"))
    @Parameter(name = "to", in = ParameterIn.QUERY, description = """
            Exclusive end of the signups range, UTC (ends in Z). Default: now.""",
            schema = @Schema(type = "string", format = "date-time"))
    public AdminStatsResponse stats(@AuthenticationPrincipal GatewayPrincipal principal,
                                    @RequestParam MultiValueMap<String, String> parameters) {
        return service.stats(principal.id(), principal.organizationId(), parameters);
    }
}
