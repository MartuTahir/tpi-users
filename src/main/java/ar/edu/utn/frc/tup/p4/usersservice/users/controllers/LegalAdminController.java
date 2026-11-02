package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CreateTermsVersionRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.LegalSettingsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.ScheduleTermsVersionRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.TermsVersionAdminResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.TermsVersionContentRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UpdateLegalSettingsRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LegalSettings;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersionSection;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersionSummary;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PlatformPermissionCheck;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.LegalSettingsService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.TermsVersionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ar.edu.utn.frc.tup.p4.usersservice.users.dto.TermsAuditPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.TermsAuditQuery;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.TermsAuditQueryService;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Administers terms-of-service versions and legal settings. The terms are platform-wide (DEC-T07):
 * only a platform account holding {@code users.legal-terms.*} reaches this slice. No organization
 * account does, its ADMIN included, and GESTOR has no access at all, not even read.
 *
 * <p>{@code @RequirePermission} answers by role while {@code authz.mode} is {@code off} or
 * {@code shadow}, and the platform administrator and an organization ADMIN share the ADMIN role.
 * Each endpoint therefore also runs {@link PlatformPermissionCheck}, which reads the caller's
 * effective permissions and organization whatever the mode.
 */
@Tag(name = "Legal Admin", description = "Terms-of-service version management, platform administrators only.")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}/admin/legal")
@RequirePermission(value = "users.legal-terms.read", legacyRoles = {"ADMIN"})
@SuppressWarnings("PMD.CommentSize")
public class LegalAdminController {

    /** Role allowed through the legacy role check; {@link PlatformPermissionCheck} narrows it to the platform. */
    private static final String ADMIN = "ADMIN";
    /** Permission that guards every read of the terms slice. */
    private static final String LEGAL_READ = "users.legal-terms.read";
    /** Permission that guards every write of the terms slice. */
    private static final String LEGAL_WRITE = "users.legal-terms.write";

    /** Successful response code shared by read operations. */
    private static final String OK = "200";
    /** Response code for a version that does not exist. */
    private static final String NOT_FOUND = "404";
    /** Response code shared by the lifecycle-conflict responses. */
    private static final String CONFLICT = "409";
    /** Error-type description shared by every "no such version" response. */
    private static final String TYPE_VERSION_NOT_FOUND = "`type`: `terms-version-not-found`.";
    /** Response code for a body past the terms-version limit. */
    private static final String PAYLOAD_TOO_LARGE = "413";
    /** Description shared by the responses to a body past the terms-version limit. */
    private static final String BODY_TOO_LARGE = "`code`: `PAYLOAD_TOO_LARGE`. The body exceeds the limit in `params.max`.";

    /** Manages the version lifecycle. */
    private final TermsVersionService termsVersions;

    /** Manages the single settings row. */
    private final LegalSettingsService settings;

    /** Reads the audit log. */
    private final TermsAuditQueryService audit;

    /** Keeps every endpoint to platform accounts, whatever the authorization mode. */
    private final PlatformPermissionCheck platformOnly;

    /**
     * @param termsVersionService manages the version lifecycle
     * @param legalSettingsService manages the single settings row
     * @param auditQueryService reads the audit log
     * @param platformPermissionCheck keeps every endpoint to platform accounts
     */
    public LegalAdminController(TermsVersionService termsVersionService, LegalSettingsService legalSettingsService,
                                TermsAuditQueryService auditQueryService,
                                PlatformPermissionCheck platformPermissionCheck) {
        this.termsVersions = termsVersionService;
        this.settings = legalSettingsService;
        this.audit = auditQueryService;
        this.platformOnly = platformPermissionCheck;
    }

    /**
     * The audit log of the terms: what admins did with versions and what people did with their
     * acceptance. Read-only on purpose: there is no way to change or remove a row.
     *
     * @param parameters optional filters: {@code action} and {@code role} (comma separated), {@code version},
     *        {@code user}, {@code from}/{@code to} (UTC instants), {@code page} and {@code size}
     * @return the requested page, newest first
     */
    @Operation(summary = "Reads the terms audit log (platform)")
    @ApiResponse(responseCode = OK, description = "A page of the audit log, newest first.")
    @ApiResponse(responseCode = "400", description = "`type`: `validation`. An unknown filter or a bad value.")
    @GetMapping("/terms-audit")
    public TermsAuditPageResponse termsAudit(@RequestParam MultiValueMap<String, String> parameters) {
        platformOnly.require(LEGAL_READ);
        return audit.search(TermsAuditQuery.from(parameters));
    }

    /**
     * @return every live version, any status, newest first
     */
    @Operation(summary = "Lists every terms version (platform)")
    @ApiResponse(responseCode = OK, description = "Every live version, including every locale's content.")
    @GetMapping("/terms-versions")
    public List<TermsVersionAdminResponse> list() {
        platformOnly.require(LEGAL_READ);
        return termsVersions.listAll().stream().map(this::toAdminResponse).toList();
    }

    /**
     * Creates a new DRAFT with its content.
     *
     * @param r the version code and its content, every locale at once
     * @return the id of the new draft
     */
    @Operation(summary = "Creates a terms-version draft (platform)")
    @ApiResponse(responseCode = "201", description = "Draft created; body has `id`.")
    @ApiResponse(responseCode = "400", description = "`type`: `validation`. Duplicate code or missing fallback locale.")
    @ApiResponse(responseCode = PAYLOAD_TOO_LARGE, description = BODY_TOO_LARGE)
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping("/terms-versions")
    @RequirePermission(value = LEGAL_WRITE, legacyRoles = {ADMIN})
    public Map<String, String> create(@Valid @RequestBody CreateTermsVersionRequest r) {
        platformOnly.require(LEGAL_WRITE);
        UUID id = termsVersions.createDraft(r.versionCode(), r.sections(), r.changeSummary());
        return Map.of("id", id.toString());
    }

    /**
     * Replaces a draft's content wholesale.
     *
     * @param id the draft to edit
     * @param r the new content, every locale at once
     */
    @Operation(summary = "Edits a terms-version draft (platform)")
    @ApiResponse(responseCode = "204", description = "Edited.")
    @ApiResponse(responseCode = NOT_FOUND, description = TYPE_VERSION_NOT_FOUND)
    @ApiResponse(responseCode = CONFLICT, description = "`type`: `terms-version-not-draft`.")
    @ApiResponse(responseCode = PAYLOAD_TOO_LARGE, description = BODY_TOO_LARGE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PatchMapping("/terms-versions/{id}")
    @RequirePermission(value = LEGAL_WRITE, legacyRoles = {ADMIN})
    public void edit(@PathVariable UUID id, @Valid @RequestBody TermsVersionContentRequest r) {
        platformOnly.require(LEGAL_WRITE);
        termsVersions.editDraft(id, r.sections(), r.changeSummary());
    }

    /**
     * Schedules a DRAFT: DRAFT -> SCHEDULED.
     *
     * @param id the draft to schedule
     * @param r the version code (when the draft has none), the effective-from date and the
     *          optional enforcement date
     */
    @Operation(summary = "Schedules a terms-version draft (platform)")
    @ApiResponse(responseCode = OK, description = "Scheduled.")
    @ApiResponse(responseCode = NOT_FOUND, description = TYPE_VERSION_NOT_FOUND)
    @ApiResponse(responseCode = CONFLICT, description = """
            `type`: `terms-cooldown-not-elapsed` (body has `next_allowed_date`),
            `terms-version-already-scheduled`, or `terms-version-not-draft`.""")
    @PostMapping("/terms-versions/{id}/schedule")
    @RequirePermission(value = LEGAL_WRITE, legacyRoles = {ADMIN})
    public void schedule(@PathVariable UUID id, @Valid @RequestBody ScheduleTermsVersionRequest r) {
        platformOnly.require(LEGAL_WRITE);
        termsVersions.schedule(id, r.versionCode(), r.effectiveFrom(), r.enforcementDate());
    }

    /**
     * Cancels a SCHEDULED version: SCHEDULED -> DRAFT.
     *
     * @param id the scheduled version to cancel
     */
    @Operation(summary = "Cancels a scheduled terms version (platform)")
    @ApiResponse(responseCode = OK, description = "Cancelled; back to DRAFT.")
    @ApiResponse(responseCode = NOT_FOUND, description = TYPE_VERSION_NOT_FOUND)
    @ApiResponse(responseCode = CONFLICT, description = "`type`: `terms-version-not-scheduled`.")
    @PostMapping("/terms-versions/{id}/cancel")
    @RequirePermission(value = LEGAL_WRITE, legacyRoles = {ADMIN})
    public void cancel(@PathVariable UUID id) {
        platformOnly.require(LEGAL_WRITE);
        termsVersions.cancelSchedule(id);
    }

    /**
     * Withdraws a DRAFT that never reached SCHEDULED (DEC-T14: logical, not physical).
     *
     * @param id the draft to withdraw
     */
    @Operation(summary = "Deletes a terms-version draft (platform)")
    @ApiResponse(responseCode = "204", description = "Deleted (never scheduled).")
    @ApiResponse(responseCode = NOT_FOUND, description = TYPE_VERSION_NOT_FOUND)
    @ApiResponse(responseCode = CONFLICT, description = "`type`: `terms-version-not-deletable`.")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/terms-versions/{id}")
    @RequirePermission(value = LEGAL_WRITE, legacyRoles = {ADMIN})
    public void delete(@PathVariable UUID id) {
        platformOnly.require(LEGAL_WRITE);
        termsVersions.deleteDraft(id);
    }

    /**
     * @return the current cooldown and fallback-locale settings
     */
    @Operation(summary = "Reads the legal settings (platform)")
    @ApiResponse(responseCode = OK, description = "The current settings.")
    @GetMapping("/settings")
    public LegalSettingsResponse getSettings() {
        platformOnly.require(LEGAL_READ);
        LegalSettings current = settings.current();
        return new LegalSettingsResponse(current.getMinDaysBetweenVersions(), current.getFallbackLocale());
    }

    /**
     * Changes the configured cooldown and fallback locale.
     *
     * @param r the new settings
     */
    @Operation(summary = "Updates the legal settings (platform)")
    @ApiResponse(responseCode = "204", description = "Updated.")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PatchMapping("/settings")
    @RequirePermission(value = LEGAL_WRITE, legacyRoles = {ADMIN})
    public void updateSettings(@Valid @RequestBody UpdateLegalSettingsRequest r) {
        platformOnly.require(LEGAL_WRITE);
        settings.update(r.minDaysBetweenVersions(), r.fallbackLocale());
    }

    // The per-role map is only ever allocated once per role actually present
    // (computeIfAbsent), but PMD cannot see that from the loop shape alone.
    @SuppressWarnings({"PMD.AvoidInstantiatingObjectsInLoops", "PMD.UnusedPrivateMethod"})
    private TermsVersionAdminResponse toAdminResponse(TermsVersion version) {
        Map<Role, Map<String, String>> sections = new EnumMap<>(Role.class);
        for (TermsVersionSection section : termsVersions.rawSections(version.getId())) {
            sections.computeIfAbsent(section.getRole(), role -> new LinkedHashMap<>())
                    .put(section.getLocale(), section.getContent());
        }
        Map<String, String> summaries = new LinkedHashMap<>();
        for (TermsVersionSummary summary : termsVersions.rawSummaries(version.getId())) {
            summaries.put(summary.getLocale(), summary.getSummary());
        }
        return new TermsVersionAdminResponse(version.getId().toString(), version.getVersionCode(),
                version.getStatus(), version.getEffectiveFrom(), version.getEnforcementDate(),
                version.getRetiredAt(), version.getCreatedAt(), version.getUpdatedAt(), sections, summaries);
    }
}
