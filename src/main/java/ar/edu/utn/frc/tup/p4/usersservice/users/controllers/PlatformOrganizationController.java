package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AvatarConfirmRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AvatarUploadRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AvatarUploadResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationBrandingRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformOrganizationCreateRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AllowedEmailDomainsRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformOrganizationPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.PlatformOrganizationResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationLogoCommandService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.PlatformOrganizationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Private platform endpoints for organization onboarding and lifecycle. */
@RestController
@RequestMapping("${app.api.private-path}/platform/organizations")
@Tag(name = "Platform organizations", description = "Provision and administer organizations on the platform.")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@SuppressWarnings("PMD.CommentSize")
public class PlatformOrganizationController {

    /** Platform organization use cases. */
    private final PlatformOrganizationService organizations;
    /** Logo upload, confirmation and removal. */
    private final OrganizationLogoCommandService logos;

    /**
     * Creates the controller.
     * @param organizationService platform organization use cases
     * @param logoCommandService logo upload, confirmation and removal
     */
    public PlatformOrganizationController(PlatformOrganizationService organizationService,
                                          OrganizationLogoCommandService logoCommandService) {
        this.organizations = organizationService;
        this.logos = logoCommandService;
    }

    /** Creates an organization and queues its first administrator invitation, or recovers a partial create.
     * @param principal gateway identity
     * @param request organization and first administrator data
     * @return the organization and safe invitation metadata
     */
    @PostMapping
    @Operation(summary = "Creates or recovers an organization and its initial administrator invitation")
    public ResponseEntity<PlatformOrganizationResponse> create(
            @AuthenticationPrincipal GatewayPrincipal principal,
            @Valid @RequestBody PlatformOrganizationCreateRequest request) {
        PlatformOrganizationService.ProvisioningResult result = organizations.create(requirePerson(principal), request);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.organization());
    }

    /** Lists the platform's organizations.
     * @param principal gateway identity
     * @param page zero-based page index
     * @param size number of entries in the page
     * @return one page of organizations
     */
    @GetMapping
    @Operation(summary = "Lists organizations for the platform console")
    public PlatformOrganizationPageResponse list(@AuthenticationPrincipal GatewayPrincipal principal,
                                                  @RequestParam(defaultValue = "0") int page,
                                                  @RequestParam(defaultValue = "20") int size) {
        return organizations.list(requirePerson(principal), page, size);
    }

    /** Reads one organization.
     * @param principal gateway identity
     * @param id organization identifier
     * @return organization details and safe initial invitation metadata
     */
    @GetMapping("/{id}")
    @Operation(summary = "Reads one platform organization")
    public PlatformOrganizationResponse get(@AuthenticationPrincipal GatewayPrincipal principal,
                                            @PathVariable UUID id) {
        return organizations.get(requirePerson(principal), id);
    }

    /** Replaces the allow-list for new organization account emails.
     * @param principal authenticated platform actor
     * @param id organization identifier
     * @param request replacement domain list
     */
    @PutMapping("/{id}/allowed-email-domains")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Replaces allowed email domains for an organization")
    public void replaceAllowedEmailDomains(@AuthenticationPrincipal GatewayPrincipal principal,
                                           @PathVariable UUID id,
                                           @Valid @RequestBody AllowedEmailDomainsRequest request) {
        organizations.replaceAllowedEmailDomains(requirePerson(principal), id, request);
    }

    /** Replaces the branding shown on the organization's login, sidebar and topbar.
     * @param principal authenticated platform actor
     * @param id organization identifier
     * @param request display name and color replace the current values (absent clears); an absent
     *        {@code logo_url} leaves the logo untouched, a value sets an external logo
     * @return the organization with its new branding
     */
    @PutMapping("/{id}/branding")
    @Operation(summary = "Replaces display name, logo and color of an organization")
    public PlatformOrganizationResponse replaceBranding(@AuthenticationPrincipal GatewayPrincipal principal,
                                                        @PathVariable UUID id,
                                                        @Valid @RequestBody OrganizationBrandingRequest request) {
        return organizations.replaceBranding(requirePerson(principal), id, request);
    }

    /** Issues a presigned URL to upload an organization logo.
     * @param principal authenticated platform actor
     * @param body content type and size of the image
     * @return the URL to PUT to, the object key and its expiry
     */
    @Operation(summary = "Presigned URL to upload an organization logo",
            description = "PUT the raw bytes to `url` within 1 minute, with the same `Content-Type` that was "
                    + "requested (it is part of the signature). Then call `PUT /{id}/logo`, or send the `key` as "
                    + "`logo_key` when creating the organization. Allowed: image/jpeg, image/png, image/webp, "
                    + "up to 2 MB.")
    @ApiResponse(responseCode = "200", description = "The upload URL, the object key and its expiry.")
    @ApiResponse(responseCode = "400", description = "`type`: `validation` or `invalid-logo`.")
    @ApiResponse(responseCode = "403", description = "`type`: `access-denied` - needs platform.organization.write.")
    @ApiResponse(responseCode = "503", description = "`type`: `storage-unavailable`.")
    @PostMapping("/logo/upload-url")
    public AvatarUploadResponse logoUploadUrl(@AuthenticationPrincipal GatewayPrincipal principal,
                                              @Valid @RequestBody AvatarUploadRequest body) {
        return logos.requestUpload(requirePerson(principal), body.contentType(), body.size());
    }

    /** Makes an uploaded object the organization logo.
     * @param principal authenticated platform actor
     * @param id organization identifier
     * @param body the key returned with the upload URL
     * @return the organization with its new {@code logo_url}
     */
    @Operation(summary = "Confirms the uploaded organization logo",
            description = "Checks the object really is an allowed image of at most 2 MB, saves it as the logo "
                    + "(replacing any previous logo or external URL) and removes the previous object. An invalid "
                    + "object is deleted.")
    @ApiResponse(responseCode = "200", description = "The organization with its new `logo_url`.")
    @ApiResponse(responseCode = "400", description = "`type`: `logo-not-uploaded` or `invalid-logo`.")
    @ApiResponse(responseCode = "403", description = "`type`: `access-denied` - the key is not the caller's.")
    @ApiResponse(responseCode = "503", description = "`type`: `storage-unavailable`.")
    @PutMapping("/{id}/logo")
    public PlatformOrganizationResponse confirmLogo(@AuthenticationPrincipal GatewayPrincipal principal,
                                                    @PathVariable UUID id,
                                                    @Valid @RequestBody AvatarConfirmRequest body) {
        return logos.confirm(requirePerson(principal), id, body.key());
    }

    /** Removes the organization logo, uploaded or external.
     * @param principal authenticated platform actor
     * @param id organization identifier
     */
    @DeleteMapping("/{id}/logo")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Removes the organization logo",
            description = "Idempotent: an organization without a logo answers 204 too.")
    public void deleteLogo(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id) {
        logos.delete(requirePerson(principal), id);
    }

    /** Suspends an organization and revokes its sessions.
     * @param principal gateway identity
     * @param id organization identifier
     */
    @PostMapping("/{id}/suspend")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Suspends an organization")
    public void suspend(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id) {
        organizations.suspend(requirePerson(principal), id);
    }

    /** Reactivates an organization; users need a new login.
     * @param principal gateway identity
     * @param id organization identifier
     */
    @PostMapping("/{id}/reactivate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Reactivates an organization")
    public void reactivate(@AuthenticationPrincipal GatewayPrincipal principal, @PathVariable UUID id) {
        organizations.reactivate(requirePerson(principal), id);
    }

    private UUID requirePerson(GatewayPrincipal principal) {
        if (principal == null || !principal.isPerson()) {
            throw ApiException.accessDenied();
        }
        return principal.id();
    }
}
