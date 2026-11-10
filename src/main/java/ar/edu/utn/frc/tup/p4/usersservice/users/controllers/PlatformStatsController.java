package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AdminStatsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PlatformPermissionCheck;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.AdminStatsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Platform-wide user statistics. A platform session carries no organization, so the gateway only
 * routes it to the platform namespace; this is where it reads the totals of every organization.
 */
@RestController
@RequestMapping("${app.api.private-path}/platform/stats")
@Tag(name = "Platform stats")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@SuppressWarnings("PMD.CommentSize")
public class PlatformStatsController {
    /** Aggregate reads. */
    private final AdminStatsService service;

    /** Keeps the route to platform accounts, whatever the authorization mode. */
    private final PlatformPermissionCheck platformOnly;

    /**
     * @param statsService aggregate reads
     * @param platformPermissionCheck keeps the route to platform accounts
     */
    public PlatformStatsController(AdminStatsService statsService, PlatformPermissionCheck platformPermissionCheck) {
        service = statsService;
        platformOnly = platformPermissionCheck;
    }

    /**
     * @param principal authenticated platform caller
     * @param parameters optional {@code from} and {@code to}
     * @return counts only, across every organization
     */
    @GetMapping
    @RequirePermission(value = UsersPermissions.PLATFORM_USER_STATS_READ, legacyRoles = {"ADMIN"})
    @Operation(summary = "Platform-wide user statistics (platform.user-stats.read)", description = """
            Same response as `GET /admin/stats`, but counting the accounts of every organization.
            Requires `platform.user-stats.read` in a platform session (no organization). A session of an
            organization is denied (403), whatever its permissions. Counts only, never people or emails;
            see `GET /admin/stats` for the meaning of every field and for `from`/`to`.""")
    @Parameter(name = "from", in = ParameterIn.QUERY, description = """
            Inclusive start of the signups range, UTC (ends in Z). Default: 12 weeks before `to`.""",
            schema = @Schema(type = "string", format = "date-time"))
    @Parameter(name = "to", in = ParameterIn.QUERY, description = """
            Exclusive end of the signups range, UTC (ends in Z). Default: now.""",
            schema = @Schema(type = "string", format = "date-time"))
    public AdminStatsResponse stats(@AuthenticationPrincipal GatewayPrincipal principal,
                                    @RequestParam MultiValueMap<String, String> parameters) {
        // The legacy role alone would let an organization ADMIN through and answer with its own organization.
        platformOnly.require(UsersPermissions.PLATFORM_USER_STATS_READ);
        return service.stats(principal.id(), principal.organizationId(), parameters);
    }
}
