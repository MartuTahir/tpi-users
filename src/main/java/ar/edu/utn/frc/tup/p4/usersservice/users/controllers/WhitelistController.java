package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AddEmailRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CreateWhitelistRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.ResolveWhitelistRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.WhitelistEntryCreatedResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.WhitelistPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.WhitelistRequestCreatedResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.WhitelistRequestResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.QueryParameters;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.QueryPaging;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.WhitelistQuery;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationResourceGuard;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Exposes email-whitelist administration and authorization-request review.
 */
@Tag(name = "Whitelist",
     description = """
             Emails authorized for professor registration, and the request queue reviewed
             by an ADMIN.""")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}/whitelist")
// Endpoint comments include the legacy and filtered-paging contract in detail.
@SuppressWarnings("PMD.CommentSize")
public class WhitelistController {

    /** Role allowed through the legacy role check. */
    private static final String ADMIN = "ADMIN";
    /** Second role allowed through the legacy role check. */
    private static final String GESTOR = "GESTOR";

    /** Successful response code shared by whitelist operations. */
    private static final String HTTP_OK = "200";
    /** Applies whitelist and authorization-request business rules. */
    private final WhitelistService whitelist;

    /** Checks actor and target organization ownership. */
    private final OrganizationResourceGuard organizationGuard;

    /**
     * Creates the controller with its whitelist service.
     *
     * @param whitelistService whitelist application service
     * @param resourceOrganizationGuard checks actor and target organization ownership
     */
    public WhitelistController(WhitelistService whitelistService,
                               OrganizationResourceGuard resourceOrganizationGuard) {
        this.whitelist = whitelistService;
        this.organizationGuard = resourceOrganizationGuard;
    }

    /**
     * Directly authorizes an email for professor or manager registration.
     * Subclasses overriding this endpoint must preserve its permission authorization.
     *
     * @param p administrator or manager authorizing the email
     * @param r email and optional role to authorize
     * @return the created whitelist-entry identifier
     */
    @Operation(summary = "Authorizes a staff email (ADMIN/GESTOR)",
               description = """
                        Direct addition without passing through the request queue. ADMIN can invite
                        ADMIN, GESTOR, or PROFESSOR. GESTOR can invite GESTOR or PROFESSOR, never ADMIN.
                        The default role is `PROFESSOR`; every successful authorization issues a staff invitation.""")
    @ApiResponse(responseCode = HTTP_OK, description = "Authorized. Returns the `id`.")
    @ApiResponse(responseCode = "409", description = """
            `type`: `duplicate-email` when the email is already authorized.
            `type`: `already-registered` when an account with that role already exists.
            `type`: `already-registered-other-role` (with `current_role`) when the account has another role.""")
    @PostMapping
    @RequirePermission(value = "users.whitelist.write", legacyRoles = {ADMIN, GESTOR})
    public WhitelistEntryCreatedResponse add(@AuthenticationPrincipal GatewayPrincipal p,
                                             @Valid @RequestBody AddEmailRequest r) {
        organizationGuard.requireWritableOrganizationActor(p);
        return new WhitelistEntryCreatedResponse(whitelist.add(p.id(), r.email(), r.role()).toString());
    }

    /** Lists authorized emails while preserving authorization in subclasses.
     * @param p administrator or manager requesting the list
     * @param page zero-based page index
     * @param size page size
     * @param parameters optional filter and sort values
     * @return authorized entries with pagination metadata
     */
    @Operation(summary = "Lists authorized emails (ADMIN/GESTOR)", description = """
            Returns a page with default ordering createdAt DESC, id DESC.
            The page index is zero-based and defaults to 0. Size defaults to 10, with a minimum of 1
            and a maximum of 100. Invalid parameters and out-of-range pages intentionally return
            HTTP 400 validation Problem Details. Only page 0 is valid for an empty whitelist.
            Optional email is literal contains across all visible rows, before counting and paging.
            Optional role is one or more roles (comma-separated or repeated) that only narrow the visible
            rows: a role the caller cannot see yields an empty page, and an unknown role is a 400.
            createdFrom/createdTo are inclusive/exclusive UTC instants. sort accepts createdAt or email;
            direction accepts asc or desc, with id in the same direction breaking ties.
            With any of these new keys present, unknown keys and repeated scalar parameters return 400,
            even for blank filters. Without new keys, extra keys are ignored and legacy page/size binding is preserved.""")
    @ApiResponse(responseCode = HTTP_OK, description = "Returns content, page, size, total_elements, and total_pages.")
    @ApiResponse(responseCode = "400", description = "`type`: `validation`. Invalid parameters or page out of range.")
    @GetMapping
    @RequirePermission(value = "users.whitelist.read", legacyRoles = {ADMIN, GESTOR})
    public WhitelistPageResponse list(@AuthenticationPrincipal GatewayPrincipal p,
                                      @RequestParam(defaultValue = "0") int page,
                                      @RequestParam(defaultValue = QueryPaging.LEGACY_DEFAULT_SIZE_PARAMETER) int size,
                                      @RequestParam MultiValueMap<String, String> parameters) {
        UUID organizationId = organizationGuard.requireReadableTenant(p);
        if (QueryParameters.isLegacyPaging(parameters, WhitelistQuery.FILTER_KEYS)) {
            return whitelist.list(p.id(), page, size, organizationId);
        }
        return whitelist.list(p.id(), parameters, organizationId);
    }

    /**
     * Removes an email authorization without changing existing accounts.
     * Subclasses overriding this endpoint must preserve its permission authorization.
     *
     * @param p  administrator or manager removing the authorization
     * @param id whitelist-entry identifier to remove
     */
    @Operation(summary = "Removes an email from the whitelist (ADMIN/GESTOR)",
               description = """
                        Does not affect accounts ALREADY created with that email: it removes
                        authorization to register and does not deactivate anyone.""")
    @ApiResponse(responseCode = HTTP_OK, description = "Removed.")
    @DeleteMapping("/{id}")
    @RequirePermission(value = "users.whitelist.write", legacyRoles = {ADMIN, GESTOR})
    public void remove(@AuthenticationPrincipal GatewayPrincipal p, @PathVariable UUID id) {
        organizationGuard.requireWritableOrganizationActor(p);
        whitelist.remove(p.id(), id);
    }

    /**
     * Creates a pending email-authorization request for ADMIN or GESTOR review.
     * Subclasses overriding this endpoint must preserve its permission authorization.
     *
     * @param p professor requesting authorization
     * @param r requested email and justification
     * @return the created request identifier
     */
    @Operation(summary = "Requests email authorization (PROFESSOR)",
               description = """
                        The path for a professor who wants to add someone but cannot authorize the
                        email directly: the professor submits a request for an ADMIN to resolve.

                        There can be only ONE pending request per email.""")
    @ApiResponse(responseCode = HTTP_OK, description = "Request created. Returns the `id`.")
    @ApiResponse(responseCode = "409", description = """
            `type`: `duplicate-email`. A pending request already exists for that email.
            `type`: `already-registered` when that email already belongs to a professor.
            `type`: `already-registered-other-role` (with `current_role`) when it belongs to another role.""")
    @PostMapping("/requests")
    @RequirePermission(value = "users.whitelist-requests.write", legacyRoles = {"PROFESSOR"})
    public WhitelistRequestCreatedResponse request(@AuthenticationPrincipal GatewayPrincipal p,
                                                   @Valid @RequestBody CreateWhitelistRequest r) {
        organizationGuard.requireWritableOrganizationActor(p);
        return new WhitelistRequestCreatedResponse(whitelist.request(p.id(), r.email(), r.reason()).toString());
    }

    /**
     * Returns the ADMIN/GESTOR review queue, including resolved requests.
     *
     * @param p administrator or manager requesting the queue
     * @return pending and resolved requests ordered from newest to oldest
     */
    @Operation(summary = "Request review queue (ADMIN/GESTOR)",
               description = """
                        Pending AND resolved requests, newest first. Resolved requests deliberately
                        remain visible: without them there is no way to see what was rejected or why.""")
    @ApiResponse(responseCode = HTTP_OK, description = """
            Each row contains `id`, `email`, `requested_by`, `status`, `reason`, `rejection_reason`,
            `created_at`, `expires_at`, and additive nullable `resolved_at` (approval/rejection timestamp).
            Status is PENDING, APPROVED, REJECTED, or EXPIRED. The response remains a complete array.""")
    @GetMapping("/requests")
    @RequirePermission(value = "users.whitelist-requests.read", legacyRoles = {ADMIN, GESTOR})
    public List<WhitelistRequestResponse> listRequests(@AuthenticationPrincipal GatewayPrincipal p) {
        UUID organizationId = organizationGuard.requireReadableTenant(p);
        return whitelist.listRequests(p.id(), organizationId);
    }

    /**
     * Approves or rejects a pending authorization request.
     * Subclasses overriding this endpoint must preserve its permission authorization.
     *
     * @param p administrator or manager resolving the request
     * @param id request identifier
     * @param r resolution and optional rejection reason
     */
    @Operation(summary = "Approves or rejects a request (ADMIN/GESTOR)",
               description = """
                        Approval authorizes the email as PROFESSOR. `rejection_reason` is required
                        when `approve` is `false`: a rejection without a reason is not useful.""")
    @ApiResponse(responseCode = HTTP_OK, description = "Request resolved.")
    @ApiResponse(responseCode = "400", description = """
             `type`: `validation`. Missing `rejection_reason` for a rejection, an already resolved
             request, or an email already authorized in the whitelist under another role.
            `type`: `whitelist-request-expired`. The request is EXPIRED or its deadline has elapsed,
            even if the expiration job has not run yet.""")
    @PatchMapping("/requests/{id}")
    @RequirePermission(value = "users.whitelist-requests.resolve", legacyRoles = {ADMIN, GESTOR})
    public void resolve(@AuthenticationPrincipal GatewayPrincipal p, @PathVariable UUID id,
                        @Valid @RequestBody ResolveWhitelistRequest r) {
        organizationGuard.requireWritableOrganizationActor(p);
        whitelist.resolve(p.id(), id, r.approve(), r.rejectionReason());
    }
}
