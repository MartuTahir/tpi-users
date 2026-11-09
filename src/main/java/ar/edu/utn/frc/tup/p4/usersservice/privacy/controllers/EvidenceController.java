package ar.edu.utn.frc.tup.p4.usersservice.privacy.controllers;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.evidence.EvidenceService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.DataRequest;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.requests.PrivacyAdminService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.security.PrivacyStrongConfirmation;
import ar.edu.utn.frc.tup.p4.usersservice.shared.gates.SkipAccountGate;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Evidence of a data-rights request: the person (or staff on their behalf) uploads a PDF, JPEG or PNG first and
 * names the returned id when the request is created; the administrators who see the request list its files and
 * download them with a privacy elevation. Every download is logged.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.TooManyMethods"})
@RestController
@RequestMapping("${app.api.private-path}")
@Tag(name = "Privacy: evidence")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
public class EvidenceController {

    /** Legacy role the permissions replace. */
    private static final String ADMIN = "ADMIN";

    /** Only a person, never a service identity. */
    private static final String PERSON = "principal.isPerson()";

    /** Evidence files. */
    private final EvidenceService evidence;

    /** Visibility checks of the administrator. */
    private final PrivacyAdminService admin;

    /** Strong confirmation. */
    private final PrivacyStrongConfirmation confirmation;

    /** Accounts. */
    private final UserRepository users;

    /**
     * @param evidenceService evidence files
     * @param adminService    visibility checks of the administrator
     * @param strong          strong confirmation
     * @param userRepository  accounts
     */
    public EvidenceController(EvidenceService evidenceService, PrivacyAdminService adminService,
                              PrivacyStrongConfirmation strong, UserRepository userRepository) {
        this.evidence = evidenceService;
        this.admin = adminService;
        this.confirmation = strong;
        this.users = userRepository;
    }

    /**
     * @param principal the person
     * @param file      a PDF, JPEG or PNG
     * @return the evidence id to name when the request is created
     * @throws IOException when the upload cannot be read
     */
    @PostMapping(value = "/me/data-requests/evidence", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(PERSON)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Upload a PDF, JPEG or PNG to attach to a request (kept for a day if unused)")
    public Map<String, String> uploadOwn(@AuthenticationPrincipal GatewayPrincipal principal,
                                         @RequestPart("file") MultipartFile file) throws IOException {
        return Map.of("evidence_id", evidence.upload(principal.id(), principal.id(), file.getBytes()).toString());
    }

    /**
     * @param principal the staff member
     * @param userId    the person the request is about (same organization)
     * @param file      a PDF, JPEG or PNG
     * @return the evidence id to name in the intake
     * @throws IOException when the upload cannot be read
     */
    @PostMapping(value = "/staff/privacy/data-requests/evidence", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_INTAKE, legacyRoles = {ADMIN, "GESTOR", "PROFESSOR"})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Upload evidence on behalf of a person of the organization, for an intake")
    public Map<String, String> uploadForPerson(@AuthenticationPrincipal GatewayPrincipal principal,
                                               @RequestParam("user_id") UUID userId,
                                               @RequestPart("file") MultipartFile file) throws IOException {
        boolean sameOrganization = !userId.equals(principal.id()) && users.findById(userId)
                .map(user -> principal.organizationId() != null
                        && principal.organizationId().equals(user.getOrganizationId())).orElse(false);
        if (!sameOrganization) {
            throw ApiException.privacy(UsersErrorCode.USERS_DATA_REQUEST_NOT_FOUND, "Not found",
                    "No such person in this organization.", Map.of());
        }
        return Map.of("evidence_id", evidence.upload(userId, principal.id(), file.getBytes()).toString());
    }

    /**
     * @param principal the administrator
     * @param id        the request
     * @return the files attached to the request (metadata only)
     */
    @GetMapping("/admin/privacy/data-requests/{id}/evidence")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Evidence attached to a request")
    public List<Map<String, Object>> listOrg(@AuthenticationPrincipal GatewayPrincipal principal,
                                             @PathVariable UUID id) {
        return evidence.list(admin.visible(PrivacyCallers.actor(principal), id));
    }

    /**
     * @param principal the administrator
     * @param id        the request
     * @return the files attached to the request (metadata only)
     */
    @GetMapping("/platform/privacy/data-requests/{id}/evidence")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_READ, legacyRoles = {ADMIN})
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Evidence attached to a platform request")
    public List<Map<String, Object>> listPlatform(@AuthenticationPrincipal GatewayPrincipal principal,
                                                  @PathVariable UUID id) {
        return evidence.list(admin.visible(PrivacyCallers.actor(principal), id));
    }

    /**
     * @param principal  the administrator
     * @param id         the request
     * @param evidenceId the file
     * @return the file (needs an active privacy elevation; the read is logged)
     */
    @GetMapping("/admin/privacy/data-requests/{id}/evidence/{evidenceId}")
    @RequirePermission(value = UsersPermissions.DATA_REQUESTS_READ, legacyRoles = {ADMIN}, sensitive = true)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Download one evidence file (needs a privacy elevation)")
    public ResponseEntity<byte[]> downloadOrg(@AuthenticationPrincipal GatewayPrincipal principal,
                                              @PathVariable UUID id, @PathVariable UUID evidenceId) {
        return download(principal, id, evidenceId);
    }

    /**
     * @param principal  the administrator
     * @param id         the request
     * @param evidenceId the file
     * @return the file (needs an active privacy elevation; the read is logged)
     */
    @GetMapping("/platform/privacy/data-requests/{id}/evidence/{evidenceId}")
    @RequirePermission(value = UsersPermissions.PLATFORM_DATA_REQUESTS_READ, legacyRoles = {ADMIN}, sensitive = true)
    @SkipAccountGate({SkipAccountGate.Gate.ONBOARDING, SkipAccountGate.Gate.TERMS})
    @Operation(summary = "Download one evidence file of a platform request (needs a privacy elevation)")
    public ResponseEntity<byte[]> downloadPlatform(@AuthenticationPrincipal GatewayPrincipal principal,
                                                   @PathVariable UUID id, @PathVariable UUID evidenceId) {
        return download(principal, id, evidenceId);
    }

    private ResponseEntity<byte[]> download(GatewayPrincipal principal, UUID id, UUID evidenceId) {
        DataRequest request = admin.visible(PrivacyCallers.actor(principal), id);
        confirmation.requireElevation(principal.id(), principal.sessionId());
        EvidenceService.Stored file = evidence.read(request, evidenceId, principal.id());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION, "attachment")
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(file.contentType())).body(file.content());
    }
}
