package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AssetConfirmRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AssetResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AssetUploadRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AssetUploadResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.AssetService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ProblemDetail;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Service-authenticated write endpoints for the content-addressed asset store. */
@Tag(name = "Assets", description = "Asset endpoints exist only when `users.assets.enabled=true`.")
@SecurityRequirement(name = OpenApiConfig.SERVICE_SCHEME)
@RestController
@ConditionalOnProperty(name = "users.assets.enabled", havingValue = "true")
@RequestMapping("${app.api.private-path}/assets")
public class AssetController {

    /** Service scope that authorizes asset writes. */
    private static final String USERS_ASSETS_WRITE = "users.assets.write";

    /** Application service for asset writes. */
    private final AssetService assets;

    /** @param assetService application service for asset writes */
    public AssetController(AssetService assetService) {
        this.assets = assetService;
    }

    /**
     * Issues a presigned URL for a service to upload bytes directly to storage.
     *
     * @param principal authenticated service principal
     * @param body requested media type and byte size
     * @return presigned upload details
     */
    @Operation(summary = "Presigned URL to upload an asset",
            description = "Requires scope `users.assets.write` and uploads raw bytes directly to storage. "
                    + "This endpoint exists only when `users.assets.enabled=true`.")
    @ApiResponse(responseCode = "200", description = "The upload URL and pending object key.")
    @ApiResponse(responseCode = "400", description = "`type`: `validation`. The requested content type "
            + "or size is invalid.",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "`type`: `access-denied`. The gateway identity is "
            + "not an authorized service or lacks `users.assets.write`.",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", description = "`type`: `storage-unavailable`. Storage is "
            + "unconfigured or unavailable.",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @PreAuthorize("hasAuthority('" + USERS_ASSETS_WRITE + "')")
    @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = USERS_ASSETS_WRITE, serviceScopes = {USERS_ASSETS_WRITE})
    @PostMapping("/upload-url")
    public AssetUploadResponse uploadUrl(@AuthenticationPrincipal GatewayPrincipal principal,
                                         @Valid @RequestBody AssetUploadRequest body) {
        return assets.requestUpload(requireService(principal), body.contentType(), body.size());
    }

    /**
     * Confirms an uploaded object, hashes its bytes and publishes the immutable asset.
     *
     * @param principal authenticated service principal
     * @param body pending object key returned by upload-url
     * @return content hash and stored metadata
     */
    @Operation(summary = "Confirms an uploaded asset",
            description = "This endpoint exists only when `users.assets.enabled=true`.")
    @ApiResponse(responseCode = "200", description = "The hash, size and content type.")
    @ApiResponse(responseCode = "400", description = "`type`: `validation`, `asset-not-uploaded` "
            + "(pending object is missing), or `invalid-asset` (uploaded object violates size or content checks).",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "`type`: `access-denied`. The pending key belongs "
            + "to another service or the gateway identity lacks `users.assets.write`.",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", description = "`type`: `storage-unavailable`. Storage is "
            + "unconfigured or unavailable.",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = "`type`: `asset-busy`. All confirmation slots are busy.",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "507", description = "`type`: `storage-quota-exceeded`. The storage quota "
            + "is exhausted.",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @PreAuthorize("hasAuthority('" + USERS_ASSETS_WRITE + "')")
    @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = USERS_ASSETS_WRITE, serviceScopes = {USERS_ASSETS_WRITE})
    @PostMapping("/confirm")
    public AssetResponse confirm(@AuthenticationPrincipal GatewayPrincipal principal,
                                 @Valid @RequestBody AssetConfirmRequest body) {
        return assets.confirm(requireService(principal), body.key());
    }

    private static String requireService(GatewayPrincipal principal) {
        if (principal == null || !principal.isService() || principal.serviceId() == null) {
            throw ApiException.accessDenied();
        }
        return principal.serviceId();
    }
}
