package ar.edu.utn.frc.tup.p4.usersservice.privacy.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.ChainTable;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditQueryService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.automation.RestoreService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.OperationsDtos.ExecutionView;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.OperationsDtos.InventoryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.OperationsDtos.JustificationBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.OperationsDtos.PreviewResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.OperationsDtos.RestoreView;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.OperationsDtos.ServiceBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.OperationsDtos.ServiceView;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.OperationsDtos.StepBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.OperationsDtos.TemplateDiff;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.OperationsDtos.TemplateVersionView;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.ElevationBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.operations.PrivacyServiceRegistry;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.operations.RequestOperationsService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.retention.RetentionTemplateService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation;
import ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What an administrator needs around a request, in the organization and in the platform namespaces: the
 * inventory with a proposed decision, the dry run, the executions and their manual steps, the audit export,
 * the template history, and, for the platform, the expected services and the restores. The permission
 * interceptor checks the effective permission and the organization of each route.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.TooManyMethods", "PMD.GodClass", "PMD.ExcessivePublicCount",
        "PMD.CouplingBetweenObjects", "PMD.ExcessiveImports"})
@RestController
@RequestMapping("${app.api.private-path}")
@Tag(name = "Privacy: request operations")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
public class RequestOperationsController {

    /** Legacy role the permissions replace. */
    private static final String ADMIN = "ADMIN";

    /** Organization namespace. */
    private static final String ORG = "/admin/privacy";

    /** Platform namespace. */
    private static final String PLATFORM = "/platform/privacy";

    /** Request operations. */
    private final RequestOperationsService operations;

    /** Audit queries. */
    private final PrivacyAuditQueryService auditQuery;

    /** Templates. */
    private final RetentionTemplateService templates;

    /** Expected services. */
    private final PrivacyServiceRegistry registry;

    /** Restores. */
    private final RestoreService restores;

    /** Strong confirmation. */
    private final PrivacyStrongConfirmation confirmation;

    /**
     * @param operationService request operations
     * @param auditQueryService audit queries
     * @param templateService   templates
     * @param serviceRegistry   expected services
     * @param restoreService    restores
     * @param strong            strong confirmation
     */
    public RequestOperationsController(RequestOperationsService operationService,
                                       PrivacyAuditQueryService auditQueryService,
                                       RetentionTemplateService templateService, PrivacyServiceRegistry serviceRegistry,
                                       RestoreService restoreService, PrivacyStrongConfirmation strong) {
        this.operations = operationService;
        this.auditQuery = auditQueryService;
        this.templates = templateService;
        this.registry = serviceRegistry;
        this.restores = restoreService;
        this.confirmation = strong;
    }

    // ---- inventory and preview ----

    /**
     * @param principal the administrator
     * @param id        the request
     * @return catalog entries the request reaches, holds and the proposed decision
     */
    @GetMapping(ORG + "/data-requests/{id}/inventory")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Inventory per service of a request with the proposed decision")
    public InventoryResponse inventoryOrg(@AuthenticationPrincipal GatewayPrincipal principal,
                                          @PathVariable UUID id) {
        return operations.inventory(PrivacyCallers.actor(principal), id);
    }

    /**
     * @param principal the administrator
     * @param id        the request
     * @return catalog entries the request reaches, holds and the proposed decision
     */
    @GetMapping(PLATFORM + "/data-requests/{id}/inventory")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Inventory per service of a platform request with the proposed decision")
    public InventoryResponse inventoryPlatform(@AuthenticationPrincipal GatewayPrincipal principal,
                                               @PathVariable UUID id) {
        return operations.inventory(PrivacyCallers.actor(principal), id);
    }

    /**
     * @param principal the administrator
     * @param id        the request
     * @return dry-run counts per service and category
     */
    @PostMapping(ORG + "/data-requests/{id}/preview")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Dry run of the execution of a request; nothing changes")
    public PreviewResponse previewOrg(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id) {
        return operations.preview(PrivacyCallers.actor(principal), id);
    }

    /**
     * @param principal the administrator
     * @param id        the request
     * @return dry-run counts per service and category
     */
    @PostMapping(PLATFORM + "/data-requests/{id}/preview")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Dry run of the execution of a platform request; nothing changes")
    public PreviewResponse previewPlatform(@AuthenticationPrincipal GatewayPrincipal principal,
                                           @PathVariable UUID id) {
        return operations.preview(PrivacyCallers.actor(principal), id);
    }

    // ---- executions and manual steps ----

    /**
     * @param principal the administrator
     * @param id        the request
     * @return its executions with the answer of each service
     */
    @GetMapping(ORG + "/data-requests/{id}/executions")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Executions of a request and what each service answered")
    public List<ExecutionView> executionsOrg(@AuthenticationPrincipal GatewayPrincipal principal,
                                             @PathVariable UUID id) {
        return operations.executions(PrivacyCallers.actor(principal), id);
    }

    /**
     * @param principal the administrator
     * @param id        the request
     * @return its executions with the answer of each service
     */
    @GetMapping(PLATFORM + "/data-requests/{id}/executions")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Executions of a platform request and what each service answered")
    public List<ExecutionView> executionsPlatform(@AuthenticationPrincipal GatewayPrincipal principal,
                                                  @PathVariable UUID id) {
        return operations.executions(PrivacyCallers.actor(principal), id);
    }

    /**
     * @param principal   the administrator
     * @param id          the request
     * @param executionId the execution
     * @param body        the strong confirmation
     * @return the executions after the resend
     */
    @PostMapping(ORG + "/data-requests/{id}/executions/{executionId}/resend")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_EXECUTE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Send the order of an execution again now")
    public List<ExecutionView> resendOrg(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id,
                                         @PathVariable UUID executionId, @Valid @RequestBody ElevationBody body) {
        return operations.resend(PrivacyCallers.actor(principal), id, executionId,
                PrivacyCallers.confirmation(body.confirmation()));
    }

    /**
     * @param principal   the administrator
     * @param id          the request
     * @param executionId the execution
     * @param body        the strong confirmation
     * @return the executions after the resend
     */
    @PostMapping(PLATFORM + "/data-requests/{id}/executions/{executionId}/resend")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_EXECUTE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Send the order of a platform execution again now")
    public List<ExecutionView> resendPlatform(@AuthenticationPrincipal GatewayPrincipal principal,
                                              @PathVariable UUID id, @PathVariable UUID executionId,
                                              @Valid @RequestBody ElevationBody body) {
        return operations.resend(PrivacyCallers.actor(principal), id, executionId,
                PrivacyCallers.confirmation(body.confirmation()));
    }

    /**
     * @param principal  the administrator
     * @param id         the request
     * @param responseId executionId:service:phase
     * @param body       code, note and confirmation
     * @return the executions after the justification
     */
    @PostMapping(ORG + "/data-requests/{id}/responses/{responseId}/justification")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_RESOLVE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Accept an answer that is not EXECUTED, with a code and a note")
    public List<ExecutionView> justifyOrg(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id,
                                          @PathVariable String responseId,
                                          @Valid @RequestBody JustificationBody body) {
        return operations.justify(PrivacyCallers.actor(principal), id, responseId, body.code(), body.note(),
                PrivacyCallers.confirmation(body.confirmation()));
    }

    /**
     * @param principal  the administrator
     * @param id         the request
     * @param responseId executionId:service:phase
     * @param body       code, note and confirmation
     * @return the executions after the justification
     */
    @PostMapping(PLATFORM + "/data-requests/{id}/responses/{responseId}/justification")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_RESOLVE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Accept an answer that is not EXECUTED in a platform request")
    public List<ExecutionView> justifyPlatform(@AuthenticationPrincipal GatewayPrincipal principal,
                                               @PathVariable UUID id, @PathVariable String responseId,
                                               @Valid @RequestBody JustificationBody body) {
        return operations.justify(PrivacyCallers.actor(principal), id, responseId, body.code(), body.note(),
                PrivacyCallers.confirmation(body.confirmation()));
    }

    /**
     * @param principal the administrator
     * @param id        the request
     * @param body      note and confirmation
     * @return 204 when registered
     */
    @PostMapping(ORG + "/data-requests/{id}/external-recipients-notified")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_RESOLVE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Register that the external recipients of the data were told")
    public ResponseEntity<Void> externalOrg(@AuthenticationPrincipal GatewayPrincipal principal,
                                            @PathVariable UUID id, @Valid @RequestBody StepBody body) {
        operations.externalRecipientsNotified(PrivacyCallers.actor(principal), id, body.note(),
                PrivacyCallers.confirmation(body.confirmation()));
        return ResponseEntity.noContent().build();
    }

    /**
     * @param principal the administrator
     * @param id        the request
     * @param body      note and confirmation
     * @return 204 when registered
     */
    @PostMapping(PLATFORM + "/data-requests/{id}/external-recipients-notified")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_RESOLVE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Register that the external recipients of a platform request's data were told")
    public ResponseEntity<Void> externalPlatform(@AuthenticationPrincipal GatewayPrincipal principal,
                                                 @PathVariable UUID id, @Valid @RequestBody StepBody body) {
        operations.externalRecipientsNotified(PrivacyCallers.actor(principal), id, body.note(),
                PrivacyCallers.confirmation(body.confirmation()));
        return ResponseEntity.noContent().build();
    }

    /**
     * @param principal the administrator
     * @param id        the request
     * @param body      note and confirmation
     * @return 204 when registered
     */
    @PostMapping(ORG + "/data-requests/{id}/delivery")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_RESOLVE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Register the delivery of the answer through the official channel")
    public ResponseEntity<Void> deliveryOrg(@AuthenticationPrincipal GatewayPrincipal principal,
                                            @PathVariable UUID id, @Valid @RequestBody StepBody body) {
        operations.delivery(PrivacyCallers.actor(principal), id, body.note(),
                PrivacyCallers.confirmation(body.confirmation()));
        return ResponseEntity.noContent().build();
    }

    /**
     * @param principal the administrator
     * @param id        the request
     * @param body      note and confirmation
     * @return 204 when registered
     */
    @PostMapping(PLATFORM + "/data-requests/{id}/delivery")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_RESOLVE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Register the delivery of the answer of a platform request through the official channel")
    public ResponseEntity<Void> deliveryPlatform(@AuthenticationPrincipal GatewayPrincipal principal,
                                                 @PathVariable UUID id, @Valid @RequestBody StepBody body) {
        operations.delivery(PrivacyCallers.actor(principal), id, body.note(),
                PrivacyCallers.confirmation(body.confirmation()));
        return ResponseEntity.noContent().build();
    }

    /**
     * @param principal the administrator
     * @param id        the request
     * @param body      the strong confirmation
     * @return the status of the request
     */
    @PostMapping(ORG + "/data-requests/{id}/informed")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_RESOLVE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Mark as informed a request whose answer was delivered by hand")
    public Map<String, String> informedOrg(@AuthenticationPrincipal GatewayPrincipal principal,
                                           @PathVariable UUID id, @Valid @RequestBody ElevationBody body) {
        return Map.of("status", operations.informed(PrivacyCallers.actor(principal), id,
                PrivacyCallers.confirmation(body.confirmation())));
    }

    /**
     * @param principal the administrator
     * @param id        the request
     * @param body      the strong confirmation
     * @return the status of the request
     */
    @PostMapping(PLATFORM + "/data-requests/{id}/informed")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_RESOLVE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Mark as informed a platform request whose answer was delivered by hand")
    public Map<String, String> informedPlatform(@AuthenticationPrincipal GatewayPrincipal principal,
                                                @PathVariable UUID id, @Valid @RequestBody ElevationBody body) {
        return Map.of("status", operations.informed(PrivacyCallers.actor(principal), id,
                PrivacyCallers.confirmation(body.confirmation())));
    }

    // ---- audit export ----

    /**
     * @param principal the administrator
     * @param table     AUDIT (default) or ACCESS
     * @return the CSV of the chain (needs an active privacy elevation; the export is itself logged)
     */
    @GetMapping(ORG + "/audit/export")
    @RequirePermission(value = UsersPermissions.PRIVACY_AUDIT_READ, legacyRoles = {ADMIN}, sensitive = true)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Export the audit trail of the organization as CSV (needs a privacy elevation)")
    public ResponseEntity<String> exportOrg(@AuthenticationPrincipal GatewayPrincipal principal,
                                            @RequestParam(defaultValue = "AUDIT") String table) {
        return csv(principal, table);
    }

    /**
     * @param principal the administrator
     * @param table     AUDIT (default) or ACCESS
     * @return the CSV of the chain (needs an active privacy elevation; the export is itself logged)
     */
    @GetMapping(PLATFORM + "/audit/export")
    @RequirePermission(value = UsersPermissions.PLATFORM_PRIVACY_AUDIT_READ, legacyRoles = {ADMIN}, sensitive = true)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Export the platform audit trail as CSV (needs a privacy elevation)")
    public ResponseEntity<String> exportPlatform(@AuthenticationPrincipal GatewayPrincipal principal,
                                                 @RequestParam(defaultValue = "AUDIT") String table) {
        return csv(principal, table);
    }

    private ResponseEntity<String> csv(GatewayPrincipal principal, String table) {
        confirmation.requireElevation(principal.id(), principal.sessionId());
        ChainTable chain = PrivacyCallers.parse(ChainTable.class, table, "table", ChainTable.AUDIT);
        if (chain != ChainTable.AUDIT && chain != ChainTable.ACCESS) {
            throw ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException.validation("table must be AUDIT or ACCESS");
        }
        String body = auditQuery.csv(PrivacyScope.key(principal.organizationId()), chain, principal.id());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"privacy-" + chain.name().toLowerCase(
                        java.util.Locale.ROOT) + ".csv\"")
                .contentType(MediaType.parseMediaType("text/csv")).body(body);
    }

    // ---- template history ----

    /**
     * @param principal the administrator
     * @return the versions of the template of the organization
     */
    @GetMapping(ORG + "/retention/template/versions")
    @RequirePermission(value = UsersPermissions.RETENTION_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Versions of the retention template of the organization")
    public List<TemplateVersionView> versionsOrg(@AuthenticationPrincipal GatewayPrincipal principal) {
        return templates.versions(PrivacyScope.key(principal.organizationId()));
    }

    /**
     * @param principal the administrator
     * @return the versions of the platform template
     */
    @GetMapping(PLATFORM + "/retention/template/versions")
    @RequirePermission(value = UsersPermissions.PLATFORM_RETENTION_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Versions of the platform retention template")
    public List<TemplateVersionView> versionsPlatform(@AuthenticationPrincipal GatewayPrincipal principal) {
        return templates.versions(PrivacyScope.key(principal.organizationId()));
    }

    /**
     * @param principal the administrator
     * @param a         first version
     * @param b         second version
     * @return the terms that differ
     */
    @GetMapping(ORG + "/retention/template/versions/{a}/diff/{b}")
    @RequirePermission(value = UsersPermissions.RETENTION_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Terms that differ between two versions of the template")
    public TemplateDiff diffOrg(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable int a,
                                @PathVariable int b) {
        return templates.diff(PrivacyScope.key(principal.organizationId()), a, b);
    }

    /**
     * @param principal the administrator
     * @param a         first version
     * @param b         second version
     * @return the terms that differ
     */
    @GetMapping(PLATFORM + "/retention/template/versions/{a}/diff/{b}")
    @RequirePermission(value = UsersPermissions.PLATFORM_RETENTION_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Terms that differ between two versions of the platform template")
    public TemplateDiff diffPlatform(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable int a,
                                     @PathVariable int b) {
        return templates.diff(PrivacyScope.key(principal.organizationId()), a, b);
    }

    // ---- expected services and restores (platform) ----

    /** @return the services the orchestrator waits for */
    @GetMapping(PLATFORM + "/services")
    @RequirePermission(value = UsersPermissions.PLATFORM_RETENTION_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Services the orchestrator waits for")
    public List<ServiceView> services() {
        return registry.list();
    }

    /**
     * @param principal the platform administrator
     * @param service   the service name
     * @param body      status, flows, response timeout and confirmation
     * @return the service after the change
     */
    @PutMapping(PLATFORM + "/services/{service}")
    @RequirePermission(value = UsersPermissions.PLATFORM_PRIVACY_SERVICES_WRITE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Add or change an expected service")
    public ServiceView changeService(@AuthenticationPrincipal GatewayPrincipal principal,
                                     @PathVariable String service, @Valid @RequestBody ServiceBody body) {
        return registry.update(PrivacyCallers.actor(principal), service, body.status(), body.flows(),
                body.responseTimeoutHours(), PrivacyCallers.confirmation(body.confirmation()));
    }

    /** @return the restores from backup, newest first */
    @GetMapping(PLATFORM + "/restores")
    @RequirePermission(value = UsersPermissions.PLATFORM_PRIVACY_AUDIT_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Restores from backup")
    public List<RestoreView> restoreList() {
        return restores.list();
    }

    /**
     * @param id the restore
     * @return the restore
     */
    @GetMapping(PLATFORM + "/restores/{id}")
    @RequirePermission(value = UsersPermissions.PLATFORM_PRIVACY_AUDIT_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "One restore from backup")
    public RestoreView restoreDetail(@PathVariable UUID id) {
        return restores.get(id);
    }
}
