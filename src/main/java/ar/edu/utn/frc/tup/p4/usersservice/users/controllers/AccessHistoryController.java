package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AccessHistoryPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.LoginHistoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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
public class AccessHistoryController {

    /** Default number of entries per page. */
    private static final String DEFAULT_PAGE_SIZE = "10";

    /** Reads the login history. */
    private final LoginHistoryService loginHistory;

    /** Resolves the ADMIN query target, so an unknown id is not "never logged in". */
    private final UserRepository users;

    /**
     * Creates the controller with its collaborators.
     *
     * @param loginHistoryService login history read service
     * @param userRepository user lookup, used only by the ADMIN query
     */
    public AccessHistoryController(LoginHistoryService loginHistoryService, UserRepository userRepository) {
        this.loginHistory = loginHistoryService;
        this.users = userRepository;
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
        return loginHistory.getHistory(p.id(), page, size);
    }

    /**
     * Lists another user's login history, newest first. ADMIN only.
     *
     * @param id the user whose history is read
     * @param page zero-based page index
     * @param size page size between 1 and 100
     * @return the requested page of that user's logins
     */
    @Operation(summary = "Another user's login history (ADMIN)",
               description = """
                        Returns the login history of the given user, newest first. Only an ADMIN
                        can read someone else's history; a person is limited to `/me/access-history`.""")
    @ApiResponse(responseCode = "200", description = """
            Page with `content`, `page`, `size`, `totalElements` and `totalPages`.""")
    @ApiResponse(responseCode = "400", description = "`type`: `validation`. Invalid paging parameters.")
    @ApiResponse(responseCode = "403", description = """
            `type`: `access-denied`. The caller is not ADMIN, or the target user does not exist.""")
    @GetMapping("/{id}/access-history")
    @PreAuthorize("hasRole('ADMIN')")
    public AccessHistoryPageResponse userHistory(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) int size) {
        users.findByIdAndDeletedAtIsNull(id).orElseThrow(ApiException::accessDenied);
        return loginHistory.getHistory(id, page, size);
    }
}
