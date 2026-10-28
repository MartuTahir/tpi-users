package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AccessHistoryPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OwnAccessHistoryPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.HistoryQuery;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.QueryParameters;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.QueryPaging;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.LoginHistoryService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationResourceGuard;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Exposes the login history of the caller and, for an ADMIN, of any user.
 */
@Tag(name = "Access History",
     description = "Successful logins of the caller, or of any user for an ADMIN, newest first.")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}")
@SuppressWarnings("PMD.CommentSize")
public class AccessHistoryController {

    /** Default number of entries per page. */
    private static final String DEFAULT_PAGE_SIZE = QueryPaging.LEGACY_DEFAULT_SIZE_PARAMETER;

    /** Reads the login history. */
    private final LoginHistoryService loginHistory;

    /** Checks persisted owner rows against gateway organization context. */
    private final OrganizationResourceGuard organizationGuard;

    /**
     * Creates the controller with its login history service.
     *
     * @param loginHistoryService login history read service
     * @param resourceOrganizationGuard checks persisted owner rows
     */
    public AccessHistoryController(LoginHistoryService loginHistoryService,
                                   OrganizationResourceGuard resourceOrganizationGuard) {
        this.loginHistory = loginHistoryService;
        this.organizationGuard = resourceOrganizationGuard;
    }

    /**
     * Lists the caller's own login history, newest first.
     * @param p the authenticated caller
     * @param page zero-based page index
     * @param size page size between 1 and 100
     * @param parameters reviewed own-history filters
     * @return the requested page of the caller's logins, without IP addresses
     */
    @Operation(summary = "My login history",
               description = """
                        Returns the caller's own successful logins, newest first. Each entry
                        contains `logged_in_at`, `user_agent`, `country` and `city`. The IP
                        address is never returned here (#148); an ADMIN reads it from
                        `/{id}/access-history`. Only the caller's own rows are ever returned.
                        Optional `loggedFrom`/`loggedTo` are UTC inclusive/exclusive instants;
                        `country` is an ISO alpha-2 code and `city` is literal contains text.
                        Ordering stays loggedInAt DESC, id DESC. With any new filter key present,
                        unknown keys and repeated scalar parameters return 400, even for blank filters.
                        Without new filter keys, extra keys are ignored and legacy page/size binding is preserved.""")
    @ApiResponse(responseCode = "200", description = """
            Page with `content`, `page`, `size`, `total_elements`, `total_pages` and
            `retention_days` (days a login is kept before it is purged).""")
    @ApiResponse(responseCode = "400", description = "`type`: `validation`. Invalid paging parameters.")
    @GetMapping("/me/access-history")
    @PreAuthorize("principal.isPerson()")
    public OwnAccessHistoryPageResponse myHistory(
            @AuthenticationPrincipal GatewayPrincipal p,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) int size,
            @RequestParam MultiValueMap<String, String> parameters) {
        UUID organizationId = organizationGuard.requireReadableOwnAccount(p);
        if (QueryParameters.isLegacyPaging(parameters, HistoryQuery.FILTER_KEYS)) {
            return loginHistory.getOwnHistory(p.id(), organizationId, page, size);
        }
        return loginHistory.getOwnHistory(p.id(), organizationId, parameters);
    }

    /**
     * Lists another user's login history, newest first. ADMIN only.
     *
     * @param id the user whose history is read
     * @param page zero-based page index
     * @param size page size between 1 and 100
     * @return the requested page of that user's logins
     * @param principal trusted gateway caller
     */
    @Operation(summary = "Another user's login history (ADMIN)",
               description = """
                        Returns the login history of the given user, newest first. Only an ADMIN
                        can read someone else's history; a person is limited to `/me/access-history`.""")
    @ApiResponse(responseCode = "200", description = """
            Page with `content`, `page`, `size`, `total_elements`, `total_pages` and
            `retention_days` (days a login is kept before it is purged).""")
    @ApiResponse(responseCode = "400", description = "`type`: `validation`. Invalid paging parameters.")
    @ApiResponse(responseCode = "403", description = """
            `type`: `access-denied`. The caller is not ADMIN, or the target user does not exist.""")
    @GetMapping("/{id}/access-history")
    @RequirePermission(value = "users.access-history.read", legacyRoles = {"ADMIN"})
    public AccessHistoryPageResponse userHistory(
            @AuthenticationPrincipal GatewayPrincipal principal,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) int size) {
        UUID organizationId = organizationGuard.requireReadableTarget(principal, id);
        return loginHistory.getHistoryOf(id, organizationId, page, size);
    }
}
