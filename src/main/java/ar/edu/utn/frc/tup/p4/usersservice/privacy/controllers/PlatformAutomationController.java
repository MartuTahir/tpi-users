package ar.edu.utn.frc.tup.p4.usersservice.privacy.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.ChainTable;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.automation.ChainTruncationService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.automation.RestoreService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.automation.RetentionSweepService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.RestoreBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.RestoreResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.SweepBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.SweepResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.TruncateBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.TruncateResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation;
import ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Platform automations: the retention sweep (dry run or real), the
 * re-application of the ledger after a restore, and the truncation of old
 * chain entries. All need the platform namespace and a strong confirmation.
 */
@SuppressWarnings("PMD.CommentSize")
@RestController
@RequestMapping("${app.api.private-path}/platform/privacy")
@Tag(name = "Privacy: platform automations")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
public class PlatformAutomationController {

    /** Legacy role the permissions replace. */
    private static final String ADMIN = "ADMIN";

    /** Word typed to run the sweep for real. */
    private static final String SWEEP_WORD = "SWEEP";

    /** Retention sweep. */
    private final RetentionSweepService sweeps;

    /** Restores. */
    private final RestoreService restores;

    /** Chain truncation. */
    private final ChainTruncationService truncation;

    /** Strong confirmation. */
    private final PrivacyStrongConfirmation confirmation;

    /**
     * @param sweepService      retention sweep
     * @param restoreService    restores
     * @param truncationService chain truncation
     * @param strong            strong confirmation
     */
    public PlatformAutomationController(RetentionSweepService sweepService, RestoreService restoreService,
                                        ChainTruncationService truncationService,
                                        PrivacyStrongConfirmation strong) {
        this.sweeps = sweepService;
        this.restores = restoreService;
        this.truncation = truncationService;
        this.confirmation = strong;
    }

    /**
     * @param principal the platform administrator
     * @param body      dry-run flag and confirmation
     * @return the rows removed, or that would be removed
     */
    @PostMapping("/retention-sweeps")
    @RequirePermission(value = UsersPermissions.PLATFORM_RETENTION_WRITE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Run the retention sweep (dry run by default; type SWEEP to run it for real)")
    public SweepResponse sweep(@AuthenticationPrincipal GatewayPrincipal principal,
                               @Valid @RequestBody SweepBody body) {
        boolean dryRun = body.dryRun() == null || body.dryRun();
        confirmation.require(principal.id(), PrivacyScope.PLATFORM, PrivacyCallers.confirmation(body.confirmation()),
                dryRun ? null : SWEEP_WORD);
        return new SweepResponse(dryRun, sweeps.run(dryRun, principal.id()));
    }

    /**
     * @param principal the platform administrator
     * @param body      confirmation with the typed word RESTORE
     * @return how many people were erased again
     */
    @PostMapping("/restores")
    @RequirePermission(value = UsersPermissions.PLATFORM_PRIVACY_RESTORES_EXECUTE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Re-apply the erasures remembered by the ledger after a restore (type RESTORE)")
    public RestoreResponse restore(@AuthenticationPrincipal GatewayPrincipal principal,
                                   @Valid @RequestBody RestoreBody body) {
        return new RestoreResponse(restores.run(PrivacyCallers.actor(principal),
                PrivacyCallers.confirmation(body.confirmation())));
    }

    /**
     * @param principal the platform administrator
     * @param body      chain, last sequence to remove and confirmation (typed chain key)
     * @return how many entries were removed
     */
    @PostMapping("/chains/truncate")
    @RequirePermission(value = UsersPermissions.PLATFORM_RETENTION_WRITE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Truncate the entries of a chain that are past the audit retention")
    public TruncateResponse truncate(@AuthenticationPrincipal GatewayPrincipal principal,
                                     @Valid @RequestBody TruncateBody body) {
        ChainTable table = PrivacyCallers.parse(ChainTable.class, body.table(), "table", null);
        return new TruncateResponse(truncation.truncate(PrivacyCallers.actor(principal), table, body.scopeKey(),
                body.upToSeq(), PrivacyCallers.confirmation(body.confirmation())));
    }
}
