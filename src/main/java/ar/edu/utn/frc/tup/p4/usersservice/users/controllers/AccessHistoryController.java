package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AccessHistoryPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.LoginHistoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Exposes the caller's own login history, newest first.
 */
@Tag(name = "Access History",
     description = "The caller's own successful logins, paginated and newest first.")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}")
public class AccessHistoryController {

    /** Default number of entries per page. */
    private static final String DEFAULT_PAGE_SIZE = "10";

    /** Reads the caller's login history. */
    private final LoginHistoryService loginHistory;

    /**
     * Creates the controller with its login history service.
     *
     * @param loginHistoryService login history read service
     */
    public AccessHistoryController(LoginHistoryService loginHistoryService) {
        this.loginHistory = loginHistoryService;
    }

    /**
     * Lists the caller's own login history, newest first.
     *
     * @param p the authenticated caller
     * @param page zero-based page index
     * @param size page size between 1 and 100
     * @return the requested page of the caller's logins
     */
    @Operation(summary = "My login history",
               description = """
                        Returns the caller's own successful logins, newest first. Each entry
                        contains `loggedInAt`, `ipAddress`, `userAgent`, `country` and `city`.
                        Only the caller's own rows are ever returned.""")
    @ApiResponse(responseCode = "200", description = """
            Page with `content`, `page`, `size`, `totalElements` and `totalPages`.""")
    @ApiResponse(responseCode = "400", description = "`type`: `validation`. Invalid paging parameters.")
    @GetMapping("/me/access-history")
    @PreAuthorize("principal.isPerson()")
    public AccessHistoryPageResponse myHistory(
            @AuthenticationPrincipal GatewayPrincipal p,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) int size) {
        return loginHistory.getMyHistory(p.id(), page, size);
    }
}
