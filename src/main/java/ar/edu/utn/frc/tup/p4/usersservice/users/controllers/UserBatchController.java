package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.ByEmailsRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.RosterByIdResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.RosterByIdsRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserBatchResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserBatchService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Machine-to-machine batch user roster lookup endpoint. */
@Tag(name = "Users",
     description = "Own account, profiles, and user administration.")
@SecurityRequirement(name = OpenApiConfig.SERVICE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}")
public class UserBatchController {

    /** Service scope that authorizes the roster lookup. */
    private static final String USERS_ROSTER_READ = "users.roster.read";

    /** Logger recording only batch size, never email addresses or bodies. */
    private static final Logger LOG = LoggerFactory.getLogger(UserBatchController.class);

    /** Batch lookup service. */
    private final UserBatchService batchService;

    /**
     * @param userBatchService batch lookup service
     */
    public UserBatchController(UserBatchService userBatchService) {
        this.batchService = userBatchService;
    }

    /**
     * Resolves a batch of email addresses for roster presentation.
     *
     * @param principal trusted gateway service caller with an organization
     * @param request non-null list of up to 500 email candidates
     * @return one row per unique email in first-occurrence order
     */
    @Operation(summary = "Batch roster lookup by email (service scope `users.roster.read`)",
               description = """
                        Machine-to-machine endpoint requiring authority `users.roster.read`.
                        Persons and services without `users.roster.read` receive `403 access-denied`.

                        **Limits:** `emails` is required and non-null with at most **500** non-null
                        elements, at most **254** characters per valid email, and a maximum request
                        body of **256 KiB** (`262144` bytes). Blank, malformed, whitespace-padded,
                        or over-254-character strings are returned as `INVALID` rows rather than
                        rejecting the batch.

                        **Wire fields (`snake_case`):** `user_id`, `email`, `first_name`, `last_name`,
                        `full_name`, `role`, `account_status`, `last_login_at`, `status`.

                        **Statuses (`status`):** `REGISTERED` (active non-deleted user of any
                        `account_status`), `INVITED` (no user, active whitelist entry), `NOT_FOUND`,
                        `INVALID`. `REGISTERED` takes precedence over `INVITED`. All profile fields
                        are `null` for non-`REGISTERED` rows, and `INVITED` exposes no whitelist
                        metadata.

                        **`last_login_at`:** UTC ISO-8601 instant (`Z`) of the latest completed 2FA
                        login that was recorded (`null` when the user never completed one). It does
                        not expire with the access history retention, and it is not a general
                        activity timestamp.

                        The service's `organization_id` query parameter (P9) scopes the lookup and is
                        required: a call without it is rejected with `403 access-denied`. The
                        organization is never accepted from the request body.""")
    @ApiResponse(responseCode = "200",
                 description = "One row per unique email in first-occurrence request order.")
    @ApiResponse(responseCode = "400",
                 description = "Structural validation failed (`emails` missing/null, > 500 elements, "
                         + "null element, unreadable JSON, or body > 256 KiB). `type`: `validation`.")
    @ApiResponse(responseCode = "401",
                 description = "No validated gateway identity. `type`: `not-authenticated`.")
    @ApiResponse(responseCode = "403",
                 description = "Caller is a person, lacks `users.roster.read` or sent no `organization_id`. "
                         + "`type`: `access-denied`.")
    @ApiResponse(responseCode = "415",
                 description = "Unsupported Content-Type. `type`: `unsupported-media-type`.")
    @PreAuthorize("hasAuthority('" + USERS_ROSTER_READ + "')")
    @RequirePermission(value = USERS_ROSTER_READ, serviceScopes = {USERS_ROSTER_READ})
    @PostMapping("/by-emails")
    public List<UserBatchResponse> byEmails(@AuthenticationPrincipal GatewayPrincipal principal,
                                            @Valid @RequestBody ByEmailsRequest request) {
        if (principal.organizationId() == null) {
            throw ApiException.accessDenied();
        }
        LOG.debug("Batch user lookup by emails: count={}", request.emails().size());
        return batchService.byEmails(request.emails(), principal.organizationId());
    }

    /**
     * Resolves a batch of user ids to their name and institutional email.
     *
     * @param principal trusted gateway service caller with an organization
     * @param request non-null list of 1 to 500 user ids
     * @return one row per distinct id in first-occurrence order
     */
    @Operation(summary = "Batch roster lookup by user id (service scope `users.roster.read`)",
               description = """
                        Machine-to-machine endpoint requiring authority `users.roster.read`.
                        Persons and services without `users.roster.read` receive `403 access-denied`.

                        `user_ids` must hold **1..500** ids. One row per distinct id in request order.
                        A row carries `user_id`, `found`, `first_names`, `last_names`, `email`, `role`
                        and `account_status`, plus the `legajo` when the account has one. `found: true` means a non-deleted account of the
                        organization in ANY status: check `account_status`. `found: false` rows carry
                        only `user_id` and `found`: that covers unknown ids, deleted accounts and ids
                        of another organization, so no email ever crosses organizations.

                        Every id is scoped to the organization of the gateway-signed `X-Organization-Id`
                        header, which is required: a call without it is rejected with
                        `403 organization-required`. The `organization_id` query parameter (P9) is
                        optional and, when sent, must match that header.""")
    @ApiResponse(responseCode = "200", description = "One row per distinct id in first-occurrence request order.")
    @ApiResponse(responseCode = "400",
                 description = "`user_ids` missing, empty, over 500 or holding a null or malformed id. "
                         + "`type`: `validation`.")
    @ApiResponse(responseCode = "401",
                 description = "No validated gateway identity. `type`: `not-authenticated`.")
    @ApiResponse(responseCode = "403",
                 description = "Caller is a person or lacks `users.roster.read` (`type`: `access-denied`), "
                         + "or the signed organization header is missing (`type`: `organization-required`).")
    @PreAuthorize("hasAuthority('" + USERS_ROSTER_READ + "')")
    @RequirePermission(value = USERS_ROSTER_READ, serviceScopes = {USERS_ROSTER_READ})
    @PostMapping("/roster/by-ids")
    public List<RosterByIdResponse> rosterByIds(@AuthenticationPrincipal GatewayPrincipal principal,
                                                @Valid @RequestBody RosterByIdsRequest request) {
        if (principal.organizationId() == null) {
            throw ApiException.accessDenied();
        }
        LOG.debug("Batch roster lookup by ids: count={}", request.userIds().size());
        return batchService.byIds(request.userIds(), principal.organizationId());
    }

    /**
     * Resolves emails using the organization injected by the gateway.
     *
     * @param principal validated service identity and organization context
     * @param request non-null list of up to 500 email candidates
     * @return one row per unique email in first-occurrence order
     */
    @Operation(summary = "Contextual batch roster lookup by email",
               description = "Requires `users.roster.read` and the service's `organization_id` query parameter "
                       + "(P9). The organization is never accepted from the request body.")
    @ApiResponse(responseCode = "200", description = "One row per unique email in first-occurrence request order.")
    @ApiResponse(responseCode = "403", description = "`type`: `access-denied`. Missing organization context.")
    @ApiResponse(responseCode = "404", description = "Cross-organization rows are classified as not found.")
    @PreAuthorize("hasAuthority('" + USERS_ROSTER_READ + "')")
    @RequirePermission(value = USERS_ROSTER_READ, serviceScopes = {USERS_ROSTER_READ})
    @PostMapping("/by-emails/contextual")
    public List<UserBatchResponse> byEmailsContextual(@AuthenticationPrincipal GatewayPrincipal principal,
                                                       @Valid @RequestBody ByEmailsRequest request) {
        if (principal.organizationId() == null) {
            throw ApiException.accessDenied();
        }
        LOG.debug("Contextual batch user lookup by emails: count={}", request.emails().size());
        return batchService.byEmails(request.emails(), principal.organizationId());
    }
}
