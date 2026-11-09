package ar.edu.utn.frc.tup.p4.usersservice.privacy.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.automation.DataBatchService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.automation.InactivityService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.BatchBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.BatchResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.ElevationBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.InactiveAccountResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.InactivityBody;
import ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Organization automations: erasure batches (preview, two approvals,
 * quarantine, execution) and inactivity warnings. The organization comes from
 * the caller; the permission interceptor checks the effective permission.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.TooManyMethods"})
@RestController
@RequestMapping("${app.api.private-path}/admin/privacy")
@Tag(name = "Privacy: batches and inactivity")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
public class OrganizationAutomationController {

    /** Legacy role the permissions replace. */
    private static final String ADMIN = "ADMIN";

    /** Batches. */
    private final DataBatchService batches;

    /** Inactivity. */
    private final InactivityService inactivity;

    /**
     * @param batchService      batches
     * @param inactivityService inactivity
     */
    public OrganizationAutomationController(DataBatchService batchService, InactivityService inactivityService) {
        this.batches = batchService;
        this.inactivity = inactivityService;
    }

    /**
     * @param principal the administrator
     * @return the batches of the organization
     */
    @GetMapping("/data-batches")
    @RequirePermission(value = UsersPermissions.DATA_BATCH_EXECUTE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Erasure batches of the organization")
    public List<BatchResponse> list(@AuthenticationPrincipal GatewayPrincipal principal) {
        return batches.list(PrivacyCallers.actor(principal));
    }

    /**
     * @param principal the administrator
     * @param id        the batch
     * @return the batch
     */
    @GetMapping("/data-batches/{id}")
    @RequirePermission(value = UsersPermissions.DATA_BATCH_EXECUTE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "One erasure batch with its people")
    public BatchResponse get(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id) {
        return batches.get(PrivacyCallers.actor(principal), id);
    }

    /**
     * @param principal the administrator
     * @param body      people, reason and confirmation
     * @return the batch with its preview
     */
    @PostMapping("/data-batches")
    @RequirePermission(value = UsersPermissions.DATA_BATCH_EXECUTE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Create an erasure batch and preview it (never the whole institution)")
    public BatchResponse create(@AuthenticationPrincipal GatewayPrincipal principal,
                                @Valid @RequestBody BatchBody body) {
        return batches.create(PrivacyCallers.actor(principal), requireManual(body.kind()),
                body.userIds(), body.reason(), PrivacyCallers.confirmation(body.confirmation()));
    }

    /**
     * @param principal the administrator
     * @param id        the batch
     * @param body      the strong confirmation
     * @return the batch (QUARANTINE after the second approver)
     */
    @PostMapping("/data-batches/{id}/approve")
    @RequirePermission(value = UsersPermissions.DATA_BATCH_EXECUTE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Approve a batch; two different administrators are needed")
    public BatchResponse approve(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id,
                                 @Valid @RequestBody ElevationBody body) {
        return batches.approve(PrivacyCallers.actor(principal), id, PrivacyCallers.confirmation(body.confirmation()));
    }

    /**
     * @param principal the administrator
     * @param id        the batch
     * @param body      the strong confirmation
     * @return the batch
     */
    @PostMapping("/data-batches/{id}/cancel")
    @RequirePermission(value = UsersPermissions.DATA_BATCH_EXECUTE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Cancel a batch that did not start running")
    public BatchResponse cancel(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id,
                                @Valid @RequestBody ElevationBody body) {
        return batches.cancel(PrivacyCallers.actor(principal), id, PrivacyCallers.confirmation(body.confirmation()));
    }

    /**
     * @param principal the administrator
     * @param id        the batch
     * @param body      password, second factor and the typed batch number
     * @return the batch with what happened to each person
     */
    @PostMapping("/data-batches/{id}/execute")
    @RequirePermission(value = UsersPermissions.DATA_BATCH_EXECUTE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Run an approved batch after its quarantine (irreversible: type the batch number)")
    public BatchResponse execute(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id,
                                 @Valid @RequestBody ElevationBody body) {
        return batches.execute(PrivacyCallers.actor(principal), id, PrivacyCallers.confirmation(body.confirmation()));
    }

    /**
     * @param principal the administrator
     * @param days      days without signing in (at least 30)
     * @return the accounts that qualify for a warning
     */
    @GetMapping("/inactivity/preview")
    @RequirePermission(value = UsersPermissions.DATA_BATCH_EXECUTE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Accounts with no sign-in for N days, without an open warning")
    public List<InactiveAccountResponse> preview(@AuthenticationPrincipal GatewayPrincipal principal,
                                                 @RequestParam int days) {
        return inactivity.preview(PrivacyCallers.actor(principal), days);
    }

    /**
     * @param principal the administrator
     * @param body      days and confirmation
     * @return how many warnings were issued
     */
    @PostMapping("/inactivity/warnings")
    @RequirePermission(value = UsersPermissions.DATA_BATCH_EXECUTE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Issue an inactivity warning to every account of the preview")
    public Map<String, Integer> warn(@AuthenticationPrincipal GatewayPrincipal principal,
                                     @Valid @RequestBody InactivityBody body) {
        return Map.of("issued", inactivity.warn(PrivacyCallers.actor(principal), body.days(),
                PrivacyCallers.confirmation(body.confirmation())));
    }

    /**
     * @param principal the administrator
     * @param body      the strong confirmation
     * @return the batch of the accounts whose warning expired
     */
    @PostMapping("/inactivity/batches")
    @RequirePermission(value = UsersPermissions.DATA_BATCH_EXECUTE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Create an erasure batch from the warnings that expired after a delivered notice")
    public BatchResponse inactivityBatch(@AuthenticationPrincipal GatewayPrincipal principal,
                                         @Valid @RequestBody ElevationBody body) {
        return inactivity.createBatch(PrivacyCallers.actor(principal),
                PrivacyCallers.confirmation(body.confirmation()));
    }

    /**
     * Only the inactivity flow may label a batch INACTIVITY.
     *
     * @param kind what the caller sent, or null
     * @return MANUAL
     */
    private static String requireManual(String kind) {
        if (kind != null && !"MANUAL".equals(kind)) {
            throw ApiException.validation("kind must be MANUAL");
        }
        return "MANUAL";
    }
}
