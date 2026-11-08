package ar.edu.utn.frc.tup.p4.usersservice.privacy.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.ChainTable;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyAuditQueryService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.audit.PrivacyScope;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.calendar.BusinessCalendarStore;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.ActionBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.AdminRequestResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.AuditEntryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.CalendarBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.CalendarResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.DataRequestResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.DecisionBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.ElevationBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.ElevationResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.FloorBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.FloorsBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.ProfileBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.ProfileResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.SummaryResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.TasksResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.TemplateDraftBody;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.TemplateResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.VerifyResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyTaskService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestDecision;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequestViews;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.PrivacyAdminService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.retention.PrivacyProfileService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.retention.RetentionTemplateService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation;
import ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CollectionPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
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
import java.util.UUID;

/**
 * Platform super admins: the requests of organization admins, of platform
 * accounts and of other super admins (a peer resolves, one approval is
 * enough), plus floors, template, calendar and profile of the platform, tasks
 * and audit. These endpoints never read the organization header: the
 * organization of a request comes from its row.
 */
// Javadoc keeps one line per @param; one controller serves the whole platform surface.
@SuppressWarnings({"PMD.CommentSize", "PMD.CouplingBetweenObjects", "PMD.GodClass",
        "PMD.TooManyMethods"})
@RestController
@RequestMapping("${app.api.private-path}/platform/privacy")
@Tag(name = "Privacy: platform")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
public class PlatformPrivacyController {

    /** Legacy role the permissions replace. */
    private static final String ADMIN = "ADMIN";

    /** Admin actions. */
    private final PrivacyAdminService admin;

    /** Tasks for admins. */
    private final PrivacyTaskService tasks;

    /** Retention terms. */
    private final RetentionTemplateService templates;

    /** Business calendar. */
    private final BusinessCalendarStore calendars;

    /** Privacy profile. */
    private final PrivacyProfileService profiles;

    /** Audit reads. */
    private final PrivacyAuditQueryService auditQuery;

    /** Double confirmation. */
    private final PrivacyStrongConfirmation confirmation;

    /** Response bodies. */
    private final DataRequestViews views;

    /**
     * @param adminService  admin actions
     * @param taskService   tasks for admins
     * @param templateService retention terms
     * @param calendarStore business calendar
     * @param profileService privacy profile
     * @param auditService  audit reads
     * @param strong        double confirmation
     * @param viewBuilder   response bodies
     */
    public PlatformPrivacyController(PrivacyAdminService adminService, PrivacyTaskService taskService,
                                     RetentionTemplateService templateService,
                                     BusinessCalendarStore calendarStore,
                                     PrivacyProfileService profileService,
                                     PrivacyAuditQueryService auditService,
                                     PrivacyStrongConfirmation strong, DataRequestViews viewBuilder) {
        this.admin = adminService;
        this.tasks = taskService;
        this.templates = templateService;
        this.calendars = calendarStore;
        this.profiles = profileService;
        this.auditQuery = auditService;
        this.confirmation = strong;
        this.views = viewBuilder;
    }

    /**
     * @param principal the super admin
     * @param status    one status, or none
     * @param page      zero-based page
     * @param size      page size
     * @return PLATFORM and PLATFORM_PEER requests, never the caller's own
     */
    @GetMapping("/data-requests/paged")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Platform inbox of data requests")
    public CollectionPageResponse<DataRequestResponse> inbox(
            @AuthenticationPrincipal GatewayPrincipal principal,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return admin.inbox(PrivacyCallers.actor(principal), PrivacyCallers.parse(
                DataRequestStatus.class, status, "status", null), page, size);
    }

    /**
     * @param principal the super admin
     * @return counts by status and overdue
     */
    @GetMapping("/data-requests/summary")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Counters of the platform inbox")
    public SummaryResponse summary(@AuthenticationPrincipal GatewayPrincipal principal) {
        return admin.summary(PrivacyCallers.actor(principal));
    }

    /**
     * @param principal the super admin
     * @param id        the request
     * @return the request, its timeline and, with an active privacy elevation, the identity
     */
    @GetMapping("/data-requests/{id}")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_READ, legacyRoles = {ADMIN},
            sensitive = true)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Detail of a platform request (logged as a sensitive read)")
    public AdminRequestResponse detail(@AuthenticationPrincipal GatewayPrincipal principal,
                                       @PathVariable UUID id) {
        return admin.detail(PrivacyCallers.actor(principal), id);
    }

    /**
     * @param principal the super admin
     * @param id        the request
     * @param body      the strong confirmation
     * @return the request with its identity verified
     */
    @PostMapping("/data-requests/{id}/verify-identity")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_RESOLVE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Verify the identity of the person (never one's own request)")
    public DataRequestResponse verifyIdentity(@AuthenticationPrincipal GatewayPrincipal principal,
                                              @PathVariable UUID id,
                                              @Valid @RequestBody ActionBody body) {
        return views.of(admin.verifyIdentity(PrivacyCallers.actor(principal), id,
                PrivacyCallers.confirmation(body.confirmation())), true);
    }

    /**
     * @param principal the super admin
     * @param id        the request
     * @param body      why the identity is not proven, with the strong confirmation
     * @return the rejected request
     */
    @PostMapping("/data-requests/{id}/reject-identity")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_RESOLVE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Reject a request whose identity could not be proven")
    public DataRequestResponse rejectIdentity(@AuthenticationPrincipal GatewayPrincipal principal,
                                              @PathVariable UUID id,
                                              @Valid @RequestBody ActionBody body) {
        return views.of(admin.rejectIdentity(PrivacyCallers.actor(principal), id, body.message(),
                PrivacyCallers.confirmation(body.confirmation())), true);
    }

    /**
     * @param principal the super admin
     * @param id        the request
     * @param body      the strong confirmation
     * @return the request in review
     */
    @PostMapping("/data-requests/{id}/review")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_RESOLVE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Open a verified request for review")
    public DataRequestResponse review(@AuthenticationPrincipal GatewayPrincipal principal,
                                      @PathVariable UUID id, @Valid @RequestBody ActionBody body) {
        return views.of(admin.startReview(PrivacyCallers.actor(principal), id,
                PrivacyCallers.confirmation(body.confirmation())), true);
    }

    /**
     * @param principal the super admin
     * @param id        the request
     * @param body      what the person must provide, with the strong confirmation
     */
    @PostMapping("/data-requests/{id}/request-info")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_RESOLVE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Ask the person for a document or clarification")
    public void requestInfo(@AuthenticationPrincipal GatewayPrincipal principal,
                            @PathVariable UUID id, @Valid @RequestBody ActionBody body) {
        admin.requestInformation(PrivacyCallers.actor(principal), id, body.message(),
                PrivacyCallers.confirmation(body.confirmation()));
    }

    /**
     * @param principal the super admin
     * @param id        the request
     * @param body      the decision, its legal basis and the strong confirmation
     * @return the decided request
     */
    @PostMapping("/data-requests/{id}/decision")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_RESOLVE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Approve, approve partially or reject (always with the legal basis)")
    public DataRequestResponse decide(@AuthenticationPrincipal GatewayPrincipal principal,
                                      @PathVariable UUID id, @Valid @RequestBody DecisionBody body) {
        return views.of(admin.decide(PrivacyCallers.actor(principal), id,
                PrivacyCallers.parse(DataRequestDecision.class, body.decision(), "decision", null),
                body.norm(), body.justification(), PrivacyCallers.joinKeys(body.scopeDataKeys()),
                PrivacyCallers.confirmation(body.confirmation())), true);
    }


    /**
     * @param principal the resolver
     * @param id        the request
     * @param body      the strong confirmation; the typed scope is the request number
     * @return the request after the execution
     */
    @PostMapping("/data-requests/{id}/execute")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_EXECUTE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Execute an approved erasure (irreversible: type the request number)")
    public DataRequestResponse execute(@AuthenticationPrincipal GatewayPrincipal principal,
                                       @PathVariable UUID id, @Valid @RequestBody ActionBody body) {
        return views.of(admin.execute(PrivacyCallers.actor(principal), id,
                PrivacyCallers.confirmation(body.confirmation())), true);
    }
    /**
     * @param principal the super admin
     * @param body      the strong confirmation
     * @return when the privacy elevation expires
     */
    @PostMapping("/elevation")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Unlock sensitive reads for this session for a few minutes")
    public ElevationResponse elevate(@AuthenticationPrincipal GatewayPrincipal principal,
                                     @Valid @RequestBody ElevationBody body) {
        return new ElevationResponse(confirmation.elevate(principal.id(), principal.sessionId(),
                PrivacyScope.PLATFORM, PrivacyCallers.confirmation(body.confirmation())));
    }

    /**
     * @param principal the super admin
     * @param openOnly  only open tasks
     * @return "My pending items"
     */
    @GetMapping("/tasks")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "My pending items")
    public TasksResponse myTasks(@AuthenticationPrincipal GatewayPrincipal principal,
                                 @RequestParam(defaultValue = "true") boolean openOnly) {
        return PrivacyTasks.of(tasks, principal.id(), openOnly);
    }

    /**
     * @return the platform floors
     */
    @GetMapping("/retention/floors")
    @RequirePermission(value = UsersPermissions.PLATFORM_RETENTION_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Platform floors per category")
    public List<FloorBody> floors() {
        return templates.floors();
    }

    /**
     * @param principal the super admin
     * @param body      the new floors and the strong confirmation
     * @return the stored floors
     */
    @PutMapping("/retention/floors")
    @RequirePermission(value = UsersPermissions.PLATFORM_RETENTION_WRITE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Change the platform floors")
    public List<FloorBody> saveFloors(@AuthenticationPrincipal GatewayPrincipal principal,
                                      @Valid @RequestBody FloorsBody body) {
        confirmation.require(principal.id(), PrivacyScope.PLATFORM,
                PrivacyCallers.confirmation(body.confirmation()), null);
        return templates.replaceFloors(body.floors(), principal.id());
    }

    /**
     * @return the platform template: draft or in force
     */
    @GetMapping("/retention/template")
    @RequirePermission(value = UsersPermissions.PLATFORM_RETENTION_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Platform retention template")
    public TemplateResponse template() {
        return templates.draftOrCurrent(PrivacyScope.PLATFORM);
    }

    /**
     * @param principal the super admin
     * @param body      the terms to change and the strong confirmation
     * @return the draft
     */
    @PutMapping("/retention/template")
    @RequirePermission(value = UsersPermissions.PLATFORM_RETENTION_WRITE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Save a draft of the platform template")
    public TemplateResponse saveDraft(@AuthenticationPrincipal GatewayPrincipal principal,
                                      @Valid @RequestBody TemplateDraftBody body) {
        confirmation.require(principal.id(), PrivacyScope.PLATFORM,
                PrivacyCallers.confirmation(body.confirmation()), null);
        return templates.saveDraft(PrivacyScope.PLATFORM, principal.id(), body.terms(),
                body.justification());
    }

    /**
     * @param principal the super admin
     * @param body      the strong confirmation
     * @return the published template
     */
    @PostMapping("/retention/template/publish")
    @RequirePermission(value = UsersPermissions.PLATFORM_RETENTION_WRITE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Publish the platform template")
    public TemplateResponse publish(@AuthenticationPrincipal GatewayPrincipal principal,
                                    @Valid @RequestBody ElevationBody body) {
        confirmation.require(principal.id(), PrivacyScope.PLATFORM,
                PrivacyCallers.confirmation(body.confirmation()), null);
        return templates.publish(PrivacyScope.PLATFORM, principal.id());
    }

    /**
     * @return the platform business calendar
     */
    @GetMapping("/calendar")
    @RequirePermission(value = UsersPermissions.PLATFORM_RETENTION_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Platform business calendar")
    public CalendarResponse calendar() {
        return PrivacyCalendars.of(calendars, PrivacyScope.PLATFORM);
    }

    /**
     * @param principal the super admin
     * @param body      the non-business dates and the strong confirmation
     * @return the stored calendar
     */
    @PutMapping("/calendar")
    @RequirePermission(value = UsersPermissions.PLATFORM_RETENTION_WRITE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Replace the platform business calendar")
    public CalendarResponse saveCalendar(@AuthenticationPrincipal GatewayPrincipal principal,
                                         @Valid @RequestBody CalendarBody body) {
        confirmation.require(principal.id(), PrivacyScope.PLATFORM,
                PrivacyCallers.confirmation(body.confirmation()), null);
        return PrivacyCalendars.replace(calendars, PrivacyScope.PLATFORM, body.days(), principal.id());
    }

    /**
     * @return the platform privacy profile
     */
    @GetMapping("/profile")
    @RequirePermission(value = UsersPermissions.PLATFORM_RETENTION_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Platform privacy profile")
    public ProfileResponse profile() {
        return profiles.get(PrivacyScope.PLATFORM);
    }

    /**
     * @param principal the super admin
     * @param body      the new profile and the strong confirmation
     * @return the stored profile
     */
    @PutMapping("/profile")
    @RequirePermission(value = UsersPermissions.PLATFORM_RETENTION_WRITE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Change the platform privacy profile")
    public ProfileResponse saveProfile(@AuthenticationPrincipal GatewayPrincipal principal,
                                       @Valid @RequestBody ProfileBody body) {
        confirmation.require(principal.id(), PrivacyScope.PLATFORM,
                PrivacyCallers.confirmation(body.confirmation()), null);
        return profiles.put(PrivacyScope.PLATFORM, principal.id(), body);
    }

    /**
     * @param principal the super admin
     * @param actorId   only this actor, or none
     * @param action    only this action, or none
     * @param page      zero-based page
     * @param size      page size
     * @return the actions of the platform chain
     */
    @GetMapping("/audit/paged")
    @RequirePermission(value = UsersPermissions.PLATFORM_PRIVACY_AUDIT_READ, legacyRoles = {ADMIN},
            sensitive = true)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Audit of actions of the platform chain")
    public CollectionPageResponse<AuditEntryResponse> auditActions(
            @AuthenticationPrincipal GatewayPrincipal principal,
            @RequestParam(name = "actor_id", required = false) UUID actorId,
            @RequestParam(required = false) String action,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return auditQuery.page(PrivacyScope.PLATFORM, ChainTable.AUDIT, actorId, action,
                principal.id(), page, size);
    }

    /**
     * @param principal the super admin
     * @param actorId   only this actor, or none
     * @param action    only this action, or none
     * @param page      zero-based page
     * @param size      page size
     * @return the sensitive reads of the platform chain
     */
    @GetMapping("/audit/access-log")
    @RequirePermission(value = UsersPermissions.PLATFORM_PRIVACY_AUDIT_READ, legacyRoles = {ADMIN},
            sensitive = true)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Audit of sensitive reads of the platform chain")
    public CollectionPageResponse<AuditEntryResponse> auditReads(
            @AuthenticationPrincipal GatewayPrincipal principal,
            @RequestParam(name = "actor_id", required = false) UUID actorId,
            @RequestParam(required = false) String action,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return auditQuery.page(PrivacyScope.PLATFORM, ChainTable.ACCESS, actorId, action,
                principal.id(), page, size);
    }

    /**
     * @param principal the super admin
     * @return what the admin did ("My movements")
     */
    @GetMapping("/audit/mine")
    @RequirePermission(value = UsersPermissions.PLATFORM_PRIVACY_AUDIT_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "My movements")
    public List<AuditEntryResponse> auditMine(@AuthenticationPrincipal GatewayPrincipal principal) {
        return auditQuery.mine(PrivacyScope.PLATFORM, principal.id());
    }

    /**
     * @return the integrity of the platform chains
     */
    @GetMapping("/audit/verify")
    @RequirePermission(value = UsersPermissions.PLATFORM_PRIVACY_AUDIT_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Verify the platform hash chains")
    public List<VerifyResponse> auditVerify() {
        return auditQuery.verify(PrivacyScope.PLATFORM);
    }
}
