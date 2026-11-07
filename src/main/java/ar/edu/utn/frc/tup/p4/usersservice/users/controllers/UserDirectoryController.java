package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.ActiveUserIdsPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.ByIdsRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserByIdResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserDirectoryPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserIdentityResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserDirectoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Service-to-service user directory for the chat module of notifications-service. */
@Tag(name = "Users",
     description = "Own account, profiles, and user administration.")
@SecurityRequirement(name = OpenApiConfig.SERVICE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}")
@SuppressWarnings("PMD.CommentSize")
public class UserDirectoryController {

    /** Success response code shared by every endpoint below. */
    private static final String OK = "200";

    /** No validated gateway identity, shared by every endpoint below. */
    private static final String UNAUTHORIZED = "401";

    /** Missing required scope, shared by every endpoint below. */
    private static final String FORBIDDEN = "403";

    /** Description for {@link #UNAUTHORIZED}. */
    private static final String NOT_AUTHENTICATED_DESC =
            "No validated gateway identity. `type`: `not-authenticated`.";

    /** Description for {@link #FORBIDDEN}. */
    private static final String ACCESS_DENIED_DESC = "Caller lacks the scope. `type`: `access-denied`.";

    /** Directory service. */
    private final UserDirectoryService directory;

    /**
     * @param userDirectoryService directory service
     */
    public UserDirectoryController(UserDirectoryService userDirectoryService) {
        this.directory = userDirectoryService;
    }

    /**
     * Searches ACTIVE accounts in the validated organization context.
     *
     * @param principal validated gateway identity and organization context
     * @param q term, 2 to 100 characters: prefix of a name, legajo or e-mail
     * @param page zero-based page index
     * @param size page size, default 20, at most 50
     * @return the requested page
     */
    @Operation(summary = "Directory search (service scope `users.directory.search`)",
               description = """
                        `q` is trimmed (2..100 characters, at most 4 words). Every word must be a
                        prefix of a first or last name (or of one of their words), in any order, so
                        `Ana Lopez` and `Lopez Ana` find the same account; the whole term also
                        matches the legajo or e-mail by prefix. Only `ACTIVE`, non-deleted accounts
                        of any role. `page` is 0-based, `size` defaults to 20 (max 50). Ordered by
                        last names, first names, id. The service's `organization_id` query parameter
                        (P9) scopes every result and is required: a call without it is `403 access-denied`.

                        **Missing scope is `403 access-denied`, not 401** (the issue asked for 401):
                        401 means "no validated identity" and sends a person to the login screen
                        (AGENTS.md rule 3). No identity at all is `401 not-authenticated`.""")
    @ApiResponse(responseCode = OK, description = "A page, empty when nothing matches.")
    @ApiResponse(responseCode = "400", description = "`q`, `page` or `size` out of range. `type`: `validation`.")
    @ApiResponse(responseCode = UNAUTHORIZED, description = NOT_AUTHENTICATED_DESC)
    @ApiResponse(responseCode = FORBIDDEN, description = ACCESS_DENIED_DESC)
    @PreAuthorize("hasAuthority('users.directory.search')")
    @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "users.directory.search",
            serviceScopes = {"users.directory.search"})
    @GetMapping("/search")
    public UserDirectoryPageResponse search(
            @AuthenticationPrincipal GatewayPrincipal principal,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "" + UserDirectoryService.DEFAULT_SIZE) int size) {
        return directory.search(q, page, size, principal.organizationId());
    }

    /**
     * Identity of one account, to validate a recipient.
     *
     * @param principal validated gateway identity and organization context
     * @param userId the account id
     * @return role, account status and name
     */
    @Operation(summary = "Identity lookup (service scope `users.identity.lookup`)",
               description = """
                        Returns `role` and `account_status` (any status; the caller decides what is
                        usable). `404 user-not-found` when the id does not exist, is deleted, or
                        belongs to another organization. The service's `organization_id` query
                        parameter (P9) scopes the lookup and is required: a call without it is
                        `403 access-denied`. Missing scope is `403 access-denied`, not 401; no identity is 401.""")
    @ApiResponse(responseCode = OK, description = "The account's identity.")
    @ApiResponse(responseCode = UNAUTHORIZED, description = NOT_AUTHENTICATED_DESC)
    @ApiResponse(responseCode = FORBIDDEN, description = ACCESS_DENIED_DESC)
    @ApiResponse(responseCode = "404", description = "Unknown or deleted account. `type`: `user-not-found`.")
    @PreAuthorize("hasAuthority('users.identity.lookup')")
    @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "users.identity.lookup",
            serviceScopes = {"users.identity.lookup"})
    @GetMapping("/lookup/{userId}")
    public UserIdentityResponse lookup(@AuthenticationPrincipal GatewayPrincipal principal,
                                       @PathVariable UUID userId) {
        return directory.lookup(userId, principal.organizationId());
    }

    /**
     * Names for a batch of ids.
     *
     * @param principal validated gateway identity and organization context
     * @param request 1 to 200 ids
     * @return one row per distinct id with {@code found}
     */
    @Operation(summary = "Batch name lookup (service scope `users.directory.by-ids`)",
               description = """
                        `user_ids` must hold 1..200 ids. One row per distinct id in request order;
                        `found: false` rows carry only `user_id`. `found: true` means a non-deleted
                        account in ANY status: check `account_status`. The service's
                        `organization_id` query parameter (P9) scopes all ids; ids from another
                        organization are returned with `found: false`. The parameter is required: a call
                        without it is `403 access-denied`. Missing scope is `403 access-denied`, not 401; no identity is 401.""")
    @ApiResponse(responseCode = OK, description = "One row per distinct id.")
    @ApiResponse(responseCode = "400", description = "`user_ids` missing, empty or over 200. `type`: `validation`.")
    @ApiResponse(responseCode = UNAUTHORIZED, description = NOT_AUTHENTICATED_DESC)
    @ApiResponse(responseCode = FORBIDDEN, description = ACCESS_DENIED_DESC)
    @PreAuthorize("hasAuthority('users.directory.by-ids')")
    @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "users.directory.by-ids",
            serviceScopes = {"users.directory.by-ids"})
    @PostMapping("/by-ids")
    public List<UserByIdResponse> byIds(@AuthenticationPrincipal GatewayPrincipal principal,
                                        @Valid @RequestBody ByIdsRequest request) {
        return directory.byIds(request.userIds(), principal.organizationId());
    }

    /**
     * Ids of every ACTIVE account, for a mass-notification fan-out.
     *
     * @param principal validated gateway identity and organization context
     * @param page zero-based page index
     * @param size page size, default 100 (max 500)
     * @return the requested page
     */
    @Operation(summary = "Active account ids (service scope `users.directory.active-ids`)",
               description = """
                        Ids of every `ACTIVE`, non-deleted account, any role - the base list a
                        mass-notification fan-out needs (e.g. the DEC-T15 Terms and Conditions
                        events). `page` is 0-based, `size` defaults to 100 (max 500). Ordered by
                        id for stable pagination across calls.

                        `content` holds the ids; `items` holds the same accounts in the same order
                        with their `organization_id` (`null` for a platform account), so a consumer
                        can resolve names per organization with `by-ids?organization_id=`. The
                        service's `organization_id` query parameter (P9) limits the page to that
                        organization; without it the list spans every organization, as it always did.

                        Missing scope is `403 access-denied`, not 401; no identity is 401.""")
    @ApiResponse(responseCode = OK, description = "A page of ids, empty past the last page.")
    @ApiResponse(responseCode = "400", description = "`page` or `size` out of range. `type`: `validation`.")
    @ApiResponse(responseCode = UNAUTHORIZED, description = NOT_AUTHENTICATED_DESC)
    @ApiResponse(responseCode = FORBIDDEN, description = ACCESS_DENIED_DESC)
    @PreAuthorize("hasAuthority('users.directory.active-ids')")
    @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "users.directory.active-ids",
            serviceScopes = {"users.directory.active-ids"})
    @GetMapping("/active-ids")
    public ActiveUserIdsPageResponse activeIds(
            @AuthenticationPrincipal GatewayPrincipal principal,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "" + UserDirectoryService.ACTIVE_IDS_DEFAULT_SIZE) int size) {
        return directory.activeIds(page, size, principal.organizationId());
    }
}
