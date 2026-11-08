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
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacySupportDenial;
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
 * The organization admin: the inbox of the people of the organization, the
 * resolver actions, the retention terms and calendar, the privacy profile,
 * "My pending items" and the audit of the organization. Requests of
 * organization admins are not here: they go to the platform.
 */
// Javadoc keeps one line per @param; one controller serves the whole admin surface.
@SuppressWarnings({"PMD.CommentSize", "PMD.CouplingBetweenObjects", "PMD.GodClass",
        "PMD.TooManyMethods"})
@RestController
@RequestMapping("${app.api.private-path}/admin/privacy")
@Tag(name = "Privacy: organization admin")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
public class OrganizationPrivacyController {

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

    /** Support sessions never reach privacy data. */
    private final PrivacySupportDenial supportDenial;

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
     * @param denial        support sessions never reach privacy data
     * @param viewBuilder   response bodies
     */
    public OrganizationPrivacyController(PrivacyAdminService adminService,
                                         PrivacyTaskService taskService,
                                         RetentionTemplateService templateService,
                                         BusinessCalendarStore calendarStore,
                                         PrivacyProfileService profileService,
                                         PrivacyAuditQueryService auditService,
                                         PrivacyStrongConfirmation strong,
                                         PrivacySupportDenial denial, DataRequestViews viewBuilder) {
        this.admin = adminService;
        this.tasks = taskService;
        this.templates = templateService;
        this.calendars = calendarStore;
        this.profiles = profileService;
        this.auditQuery = auditService;
        this.confirmation = strong;
        this.supportDenial = denial;
        this.views = viewBuilder;
    }

    /**
     * @param principal the admin
     * @param status    one status, or none
     * @param page      zero-based page
     * @param size      page size
     * @return the inbox of the organization (never the caller's own requests)
     */
    @GetMapping("/data-requests/paged")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Inbox of data requests of my organization")
    public CollectionPageResponse<DataRequestResponse> inbox(
            @AuthenticationPrincipal GatewayPrincipal principal,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        supportDenial.requireNoSupportSession(principal);
        return admin.inbox(PrivacyCallers.actor(principal), PrivacyCallers.parse(
                DataRequestStatus.class, status, "status", null), page, size);
    }

    /**
     * @param principal the admin
     * @return counts by status and overdue
     */
    @GetMapping("/data-requests/summary")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Counters of the inbox")
    public SummaryResponse summary(@AuthenticationPrincipal GatewayPrincipal principal) {
        supportDenial.requireNoSupportSession(principal);
        return admin.summary(PrivacyCallers.actor(principal));
    }

    /**
     * @param principal the admin
     * @param id        the request
     * @return the request, its timeline and, with an active privacy elevation, the identity
     */
    @GetMapping("/data-requests/{id}")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_READ, legacyRoles = {ADMIN},
            sensitive = true)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Detail of a request (always logged as a sensitive read)")
    public AdminRequestResponse detail(@AuthenticationPrincipal GatewayPrincipal principal,
                                       @PathVariable UUID id) {
        supportDenial.requireNoSupportSession(principal);
        return admin.detail(PrivacyCallers.actor(principal), id);
    }

    /**
     * @param principal the admin
     * @param id        the request
     * @param body      the strong confirmation
     * @return the request with its identity verified
     */
    @PostMapping("/data-requests/{id}/verify-identity")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_RESOLVE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Verify the identity of the person (resolvers only, never their own)")
    public DataRequestResponse verifyIdentity(@AuthenticationPrincipal GatewayPrincipal principal,
                                              @PathVariable UUID id,
                                              @Valid @RequestBody ActionBody body) {
        supportDenial.requireNoSupportSession(principal);
        return views.of(admin.verifyIdentity(PrivacyCallers.actor(principal), id,
                PrivacyCallers.confirmation(body.confirmation())), true);
    }

    /**
     * @param principal the admin
     * @param id        the request
     * @param body      why the identity is not proven, with the strong confirmation
     * @return the rejected request
     */
    @PostMapping("/data-requests/{id}/reject-identity")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_RESOLVE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Reject a request whose identity could not be proven")
    public DataRequestResponse rejectIdentity(@AuthenticationPrincipal GatewayPrincipal principal,
                                              @PathVariable UUID id,
                                              @Valid @RequestBody ActionBody body) {
        supportDenial.requireNoSupportSession(principal);
        return views.of(admin.rejectIdentity(PrivacyCallers.actor(principal), id, body.message(),
                PrivacyCallers.confirmation(body.confirmation())), true);
    }

    /**
     * @param principal the admin
     * @param id        the request
     * @param body      the strong confirmation
     * @return the request in review
     */
    @PostMapping("/data-requests/{id}/review")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_RESOLVE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Open a verified request for review")
    public DataRequestResponse review(@AuthenticationPrincipal GatewayPrincipal principal,
                                      @PathVariable UUID id, @Valid @RequestBody ActionBody body) {
        supportDenial.requireNoSupportSession(principal);
        return views.of(admin.startReview(PrivacyCallers.actor(principal), id,
                PrivacyCallers.confirmation(body.confirmation())), true);
    }

    /**
     * @param principal the admin
     * @param id        the request
     * @param body      what the person must provide, with the strong confirmation
     */
    @PostMapping("/data-requests/{id}/request-info")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_RESOLVE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Ask the person for a document or clarification (the deadline keeps running)")
    public void requestInfo(@AuthenticationPrincipal GatewayPrincipal principal,
                            @PathVariable UUID id, @Valid @RequestBody ActionBody body) {
        supportDenial.requireNoSupportSession(principal);
        admin.requestInformation(PrivacyCallers.actor(principal), id, body.message(),
                PrivacyCallers.confirmation(body.confirmation()));
    }

    /**
     * @param principal the admin
     * @param id        the request
     * @param body      the decision, its legal basis and the strong confirmation
     * @return the decided request
     */
    @PostMapping("/data-requests/{id}/decision")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_RESOLVE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Approve, approve partially or reject (always with the legal basis)")
    public DataRequestResponse decide(@AuthenticationPrincipal GatewayPrincipal principal,
                                      @PathVariable UUID id, @Valid @RequestBody DecisionBody body) {
        supportDenial.requireNoSupportSession(principal);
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
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_EXECUTE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Execute an approved erasure (irreversible: type the request number)")
    public DataRequestResponse execute(@AuthenticationPrincipal GatewayPrincipal principal,
                                       @PathVariable UUID id, @Valid @RequestBody ActionBody body) {
        return views.of(admin.execute(PrivacyCallers.actor(principal), id,
                PrivacyCallers.confirmation(body.confirmation())), true);
    }
    /**
     * @param principal the admin
     * @param body      the strong confirmation
     * @return when the privacy elevation expires
     */
    @PostMapping("/elevation")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Unlock sensitive reads for this session for a few minutes")
    public ElevationResponse elevate(@AuthenticationPrincipal GatewayPrincipal principal,
                                     @Valid @RequestBody ElevationBody body) {
        supportDenial.requireNoSupportSession(principal);
        return new ElevationResponse(confirmation.elevate(principal.id(), principal.sessionId(),
                PrivacyScope.key(principal.organizationId()),
                PrivacyCallers.confirmation(body.confirmation())));
    }

    /**
     * @param principal the admin
     * @param openOnly  only open tasks
     * @return "My pending items", with the open counter
     */
    @GetMapping("/tasks")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "My pending items")
    public TasksResponse myTasks(@AuthenticationPrincipal GatewayPrincipal principal,
                                 @RequestParam(defaultValue = "true") boolean openOnly) {
        return PrivacyTasks.of(tasks, principal.id(), openOnly);
    }

    /**
     * @param principal the admin
     * @return the terms being edited, or the ones in force
     */
    @GetMapping("/retention/template")
    @RequirePermission(value = UsersPermissions.RETENTION_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Retention template: draft or in force")
    public TemplateResponse template(@AuthenticationPrincipal GatewayPrincipal principal) {
        return templates.draftOrCurrent(PrivacyScope.key(principal.organizationId()));
    }

    /**
     * @param principal the admin
     * @param body      the terms to change and the strong confirmation
     * @return the draft
     */
    @PutMapping("/retention/template")
    @RequirePermission(value = UsersPermissions.RETENTION_WRITE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Save a draft; terms are validated against the platform floors")
    public TemplateResponse saveDraft(@AuthenticationPrincipal GatewayPrincipal principal,
                                      @Valid @RequestBody TemplateDraftBody body) {
        supportDenial.requireNoSupportSession(principal);
        confirmation.require(principal.id(), PrivacyScope.key(principal.organizationId()),
                PrivacyCallers.confirmation(body.confirmation()), null);
        return templates.saveDraft(PrivacyScope.key(principal.organizationId()), principal.id(),
                body.terms(), body.justification());
    }

    /**
     * @param principal the admin
     * @param body      the strong confirmation
     * @return the template (PUBLISHED, or PENDING_APPROVAL when a second admin must approve)
     */
    @PostMapping("/retention/template/publish")
    @RequirePermission(value = UsersPermissions.RETENTION_WRITE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Publish the draft")
    public TemplateResponse publish(@AuthenticationPrincipal GatewayPrincipal principal,
                                    @Valid @RequestBody ElevationBody body) {
        supportDenial.requireNoSupportSession(principal);
        confirmation.require(principal.id(), PrivacyScope.key(principal.organizationId()),
                PrivacyCallers.confirmation(body.confirmation()), null);
        return templates.publish(PrivacyScope.key(principal.organizationId()), principal.id());
    }

    /**
     * @param principal the second admin
     * @param body      the strong confirmation
     * @return the published template
     */
    @PostMapping("/retention/template/approve")
    @RequirePermission(value = UsersPermissions.RETENTION_WRITE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Approve, as the second admin, a template with a term below the recommended one")
    public TemplateResponse approve(@AuthenticationPrincipal GatewayPrincipal principal,
                                    @Valid @RequestBody ElevationBody body) {
        supportDenial.requireNoSupportSession(principal);
        confirmation.require(principal.id(), PrivacyScope.key(principal.organizationId()),
                PrivacyCallers.confirmation(body.confirmation()), null);
        return templates.approve(PrivacyScope.key(principal.organizationId()), principal.id());
    }

    /**
     * @param principal the admin
     * @return the non-business dates of the organization
     */
    @GetMapping("/calendar")
    @RequirePermission(value = UsersPermissions.RETENTION_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Business calendar of the organization")
    public CalendarResponse calendar(@AuthenticationPrincipal GatewayPrincipal principal) {
        return PrivacyCalendars.of(calendars, PrivacyScope.key(principal.organizationId()));
    }

    /**
     * @param principal the admin
     * @param body      the non-business dates and the strong confirmation
     * @return the stored calendar
     */
    @PutMapping("/calendar")
    @RequirePermission(value = UsersPermissions.RETENTION_WRITE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Replace the business calendar")
    public CalendarResponse saveCalendar(@AuthenticationPrincipal GatewayPrincipal principal,
                                         @Valid @RequestBody CalendarBody body) {
        supportDenial.requireNoSupportSession(principal);
        String scope = PrivacyScope.key(principal.organizationId());
        confirmation.require(principal.id(), scope, PrivacyCallers.confirmation(body.confirmation()),
                null);
        return PrivacyCalendars.replace(calendars, scope, body.days(), principal.id());
    }

    /**
     * @param principal the admin
     * @return the privacy profile of the organization
     */
    @GetMapping("/profile")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Privacy profile of the organization")
    public ProfileResponse profile(@AuthenticationPrincipal GatewayPrincipal principal) {
        return profiles.get(PrivacyScope.key(principal.organizationId()));
    }

    /**
     * @param principal the admin
     * @param body      the new profile and the strong confirmation
     * @return the stored profile
     */
    @PutMapping("/profile")
    @RequirePermission(value = UsersPermissions.PRIVACY_PROFILE_WRITE, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Change the privacy profile (responsible, contact, AAIP registration)")
    public ProfileResponse saveProfile(@AuthenticationPrincipal GatewayPrincipal principal,
                                       @Valid @RequestBody ProfileBody body) {
        supportDenial.requireNoSupportSession(principal);
        String scope = PrivacyScope.key(principal.organizationId());
        confirmation.require(principal.id(), scope, PrivacyCallers.confirmation(body.confirmation()),
                null);
        return profiles.put(scope, principal.id(), body);
    }

    /**
     * @param principal the admin
     * @param actorId   only this actor, or none
     * @param action    only this action, or none
     * @param page      zero-based page
     * @param size      page size
     * @return the actions of the organization chain
     */
    @GetMapping("/audit/paged")
    @RequirePermission(value = UsersPermissions.PRIVACY_AUDIT_READ, legacyRoles = {ADMIN},
            sensitive = true)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Audit of actions of my organization")
    public CollectionPageResponse<AuditEntryResponse> auditActions(
            @AuthenticationPrincipal GatewayPrincipal principal,
            @RequestParam(name = "actor_id", required = false) UUID actorId,
            @RequestParam(required = false) String action,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        supportDenial.requireNoSupportSession(principal);
        return auditQuery.page(PrivacyScope.key(principal.organizationId()), ChainTable.AUDIT,
                actorId, action, principal.id(), page, size);
    }

    /**
     * @param principal the admin
     * @param actorId   only this actor, or none
     * @param action    only this action, or none
     * @param page      zero-based page
     * @param size      page size
     * @return the sensitive reads of the organization chain
     */
    @GetMapping("/audit/access-log")
    @RequirePermission(value = UsersPermissions.PRIVACY_AUDIT_READ, legacyRoles = {ADMIN},
            sensitive = true)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Audit of sensitive reads of my organization")
    public CollectionPageResponse<AuditEntryResponse> auditReads(
            @AuthenticationPrincipal GatewayPrincipal principal,
            @RequestParam(name = "actor_id", required = false) UUID actorId,
            @RequestParam(required = false) String action,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        supportDenial.requireNoSupportSession(principal);
        return auditQuery.page(PrivacyScope.key(principal.organizationId()), ChainTable.ACCESS,
                actorId, action, principal.id(), page, size);
    }

    /**
     * @param principal the admin
     * @return what the admin did ("My movements")
     */
    @GetMapping("/audit/mine")
    @RequirePermission(value = UsersPermissions.PRIVACY_AUDIT_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "My movements")
    public List<AuditEntryResponse> auditMine(@AuthenticationPrincipal GatewayPrincipal principal) {
        return auditQuery.mine(PrivacyScope.key(principal.organizationId()), principal.id());
    }

    /**
     * @param principal the admin
     * @return the integrity of the organization chains
     */
    @GetMapping("/audit/verify")
    @RequirePermission(value = UsersPermissions.PRIVACY_AUDIT_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Verify the hash chains of my organization")
    public List<VerifyResponse> auditVerify(@AuthenticationPrincipal GatewayPrincipal principal) {
        return auditQuery.verify(PrivacyScope.key(principal.organizationId()));
    }
}
