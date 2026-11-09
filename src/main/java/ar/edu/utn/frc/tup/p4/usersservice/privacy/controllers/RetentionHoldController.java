package ar.edu.utn.frc.tup.p4.usersservice.privacy.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.ActionBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.HoldBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.HoldRequestResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.HoldResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.holds.HoldRequestService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.holds.RetentionHoldService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Retention holds and the hold requests of other services, in the
 * organization and in the platform. Each namespace reaches only the holds of
 * its own scope; the permission interceptor checks the effective permission.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.TooManyMethods", "PMD.AvoidDuplicateLiterals"})
@RestController
@RequestMapping("${app.api.private-path}")
@Tag(name = "Privacy: retention holds")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
public class RetentionHoldController {

    /** Legacy role the permissions replace. */
    private static final String ADMIN = "ADMIN";

    /** Organization namespace. */
    private static final String ORG = "/admin/privacy";

    /** Platform namespace. */
    private static final String PLATFORM = "/platform/privacy";

    /** Holds. */
    private final RetentionHoldService holds;

    /** Hold requests. */
    private final HoldRequestService requests;

    /**
     * @param holdService    holds
     * @param requestService hold requests
     */
    public RetentionHoldController(RetentionHoldService holdService, HoldRequestService requestService) {
        this.holds = holdService;
        this.requests = requestService;
    }

    /**
     * @param principal the administrator
     * @return the holds of the organization
     */
    @GetMapping(ORG + "/retention-holds")
    @RequirePermission(value = UsersPermissions.RETENTION_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Holds of the organization")
    public List<HoldResponse> listOrg(@AuthenticationPrincipal GatewayPrincipal principal) {
        return holds.list(PrivacyCallers.actor(principal));
    }

    /**
     * @param principal the administrator
     * @param body      person, reason, justification and confirmation
     * @return the hold (PLACING until every service acknowledged)
     */
    @PostMapping(ORG + "/retention-holds")
    @RequirePermission(value = UsersPermissions.RETENTION_HOLDS_WRITE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Place a retention hold on a person of the organization")
    public HoldResponse placeOrg(@AuthenticationPrincipal GatewayPrincipal principal,
                                 @Valid @RequestBody HoldBody body) {
        return holds.place(PrivacyCallers.actor(principal), body.userId(), body.reasonCode(),
                body.justification(), PrivacyCallers.confirmation(body.confirmation()));
    }

    /**
     * @param principal the administrator
     * @param id        the hold
     * @param body      justification (message) and confirmation
     * @return the hold
     */
    @PostMapping(ORG + "/retention-holds/{id}/release")
    @RequirePermission(value = UsersPermissions.RETENTION_HOLDS_WRITE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Release a hold; blocked executions are re-issued")
    public HoldResponse releaseOrg(@AuthenticationPrincipal GatewayPrincipal principal,
                                   @PathVariable UUID id, @Valid @RequestBody ActionBody body) {
        return holds.release(PrivacyCallers.actor(principal), id, body.message(),
                PrivacyCallers.confirmation(body.confirmation()));
    }

    /**
     * @param principal the administrator
     * @return the hold requests of the organization
     */
    @GetMapping(ORG + "/retention-hold-requests")
    @RequirePermission(value = UsersPermissions.RETENTION_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Hold requests from other services")
    public List<HoldRequestResponse> requestsOrg(@AuthenticationPrincipal GatewayPrincipal principal) {
        return requests.list(PrivacyCallers.actor(principal));
    }

    /**
     * @param principal the administrator
     * @param id        the hold request
     * @param body      justification (message) and confirmation
     * @return the request
     */
    @PostMapping(ORG + "/retention-hold-requests/{id}/accept")
    @RequirePermission(value = UsersPermissions.RETENTION_HOLDS_WRITE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Accept a hold request: places the hold")
    public HoldRequestResponse acceptOrg(@AuthenticationPrincipal GatewayPrincipal principal,
                                         @PathVariable UUID id, @Valid @RequestBody ActionBody body) {
        return requests.accept(PrivacyCallers.actor(principal), id, body.message(),
                PrivacyCallers.confirmation(body.confirmation()));
    }

    /**
     * @param principal the administrator
     * @param id        the hold request
     * @param body      justification (message) and confirmation
     * @return the request
     */
    @PostMapping(ORG + "/retention-hold-requests/{id}/reject")
    @RequirePermission(value = UsersPermissions.RETENTION_HOLDS_WRITE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Reject a hold request")
    public HoldRequestResponse rejectOrg(@AuthenticationPrincipal GatewayPrincipal principal,
                                         @PathVariable UUID id, @Valid @RequestBody ActionBody body) {
        return requests.reject(PrivacyCallers.actor(principal), id, body.message(),
                PrivacyCallers.confirmation(body.confirmation()));
    }

    /**
     * @param principal the platform administrator
     * @return the holds of the platform accounts
     */
    @GetMapping(PLATFORM + "/retention-holds")
    @RequirePermission(value = UsersPermissions.PLATFORM_RETENTION_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Holds of the platform accounts")
    public List<HoldResponse> listPlatform(@AuthenticationPrincipal GatewayPrincipal principal) {
        return holds.list(PrivacyCallers.actor(principal));
    }

    /**
     * @param principal the platform administrator
     * @param body      person, reason, justification and confirmation
     * @return the hold
     */
    @PostMapping(PLATFORM + "/retention-holds")
    @RequirePermission(value = UsersPermissions.PLATFORM_RETENTION_WRITE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Place a retention hold on a platform account")
    public HoldResponse placePlatform(@AuthenticationPrincipal GatewayPrincipal principal,
                                      @Valid @RequestBody HoldBody body) {
        return holds.place(PrivacyCallers.actor(principal), body.userId(), body.reasonCode(),
                body.justification(), PrivacyCallers.confirmation(body.confirmation()));
    }

    /**
     * @param principal the platform administrator
     * @param id        the hold
     * @param body      justification (message) and confirmation
     * @return the hold
     */
    @PostMapping(PLATFORM + "/retention-holds/{id}/release")
    @RequirePermission(value = UsersPermissions.PLATFORM_RETENTION_WRITE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Release a platform hold; blocked executions are re-issued")
    public HoldResponse releasePlatform(@AuthenticationPrincipal GatewayPrincipal principal,
                                        @PathVariable UUID id, @Valid @RequestBody ActionBody body) {
        return holds.release(PrivacyCallers.actor(principal), id, body.message(),
                PrivacyCallers.confirmation(body.confirmation()));
    }

    /**
     * @param principal the platform administrator
     * @return the hold requests of the platform accounts
     */
    @GetMapping(PLATFORM + "/retention-hold-requests")
    @RequirePermission(value = UsersPermissions.PLATFORM_RETENTION_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Hold requests about platform accounts")
    public List<HoldRequestResponse> requestsPlatform(@AuthenticationPrincipal GatewayPrincipal principal) {
        return requests.list(PrivacyCallers.actor(principal));
    }

    /**
     * @param principal the platform administrator
     * @param id        the hold request
     * @param body      justification (message) and confirmation
     * @return the request
     */
    @PostMapping(PLATFORM + "/retention-hold-requests/{id}/accept")
    @RequirePermission(value = UsersPermissions.PLATFORM_RETENTION_WRITE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Accept a platform hold request: places the hold")
    public HoldRequestResponse acceptPlatform(@AuthenticationPrincipal GatewayPrincipal principal,
                                              @PathVariable UUID id, @Valid @RequestBody ActionBody body) {
        return requests.accept(PrivacyCallers.actor(principal), id, body.message(),
                PrivacyCallers.confirmation(body.confirmation()));
    }

    /**
     * @param principal the platform administrator
     * @param id        the hold request
     * @param body      justification (message) and confirmation
     * @return the request
     */
    @PostMapping(PLATFORM + "/retention-hold-requests/{id}/reject")
    @RequirePermission(value = UsersPermissions.PLATFORM_RETENTION_WRITE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Reject a platform hold request")
    public HoldRequestResponse rejectPlatform(@AuthenticationPrincipal GatewayPrincipal principal,
                                              @PathVariable UUID id, @Valid @RequestBody ActionBody body) {
        return requests.reject(PrivacyCallers.actor(principal), id, body.message(),
                PrivacyCallers.confirmation(body.confirmation()));
    }
}
