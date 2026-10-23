package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AvatarConfirmRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AvatarUploadRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AvatarUploadResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserMeResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.BannerService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * The caller's own profile banner. Same flow and wire shape as the avatar
 * ({@code AvatarController}): the image never passes through this service, it
 * is uploaded straight to the object storage with a presigned URL. The request
 * and response records are the avatar's on purpose, so a client reuses one
 * upload routine for both images.
 */
@Tag(name = "Banner", description = "The caller's own profile banner.")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}/me/banner")
public class BannerController {

    /** Issues upload URLs and keeps the banner reference. */
    private final BannerService banners;
    /** Builds the {@code /me} response returned after a change. */
    private final UserService users;

    /**
     * @param bannerService banner application service
     * @param userService user application service
     */
    public BannerController(BannerService bannerService, UserService userService) {
        this.banners = bannerService;
        this.users = userService;
    }

    /**
     * Asks for a presigned URL to upload a new banner.
     *
     * @param p authenticated caller
     * @param body content type and size of the image
     * @return the URL to PUT to, the object key and its expiry
     */
    @Operation(summary = "Presigned URL to upload a banner",
            description = "PUT the raw bytes to `url` within 1 minute, with the same "
                    + "`Content-Type` that was requested (it is part of the signature). "
                    + "Then call `PUT /me/banner` with the `key`. Allowed: image/jpeg, "
                    + "image/png, image/webp, up to 5 MB. Recommended size: 1200 x 400 px.")
    @ApiResponse(responseCode = "200", description = "The upload URL, the object key and its expiry.")
    @ApiResponse(responseCode = "400", description = "`type`: `validation` or `invalid-banner` - "
            + "missing fields, a disallowed content type or a size outside 1 byte - 5 MB.")
    @ApiResponse(responseCode = "503", description = "`type`: `storage-unavailable`.")
    @PostMapping("/upload-url")
    public AvatarUploadResponse uploadUrl(@AuthenticationPrincipal GatewayPrincipal p,
                                          @Valid @RequestBody AvatarUploadRequest body) {
        return banners.requestUpload(requirePerson(p), body.contentType(), body.size());
    }

    /**
     * Confirms an upload and makes it the caller's banner.
     *
     * @param p authenticated caller
     * @param body the key returned with the upload URL
     * @return the caller's profile after the change
     */
    @Operation(summary = "Confirms the uploaded banner",
            description = "Checks the object really is an allowed image of at most 5 MB, "
                    + "saves it as the banner and removes the previous one. An invalid "
                    + "object is deleted.")
    @ApiResponse(responseCode = "200", description = "The caller's profile with the new `banner_url`.")
    @ApiResponse(responseCode = "400", description = "`type`: `invalid-banner`.")
    @ApiResponse(responseCode = "403", description = "`type`: `access-denied` - the key is not the caller's.")
    @ApiResponse(responseCode = "404", description = "`type`: `banner-not-uploaded` - nothing was "
            + "uploaded under that key (or the upload URL expired).")
    @ApiResponse(responseCode = "409", description = "`type`: `banner-conflict` - the profile was changed "
            + "concurrently, so nothing was saved; retry.")
    @ApiResponse(responseCode = "503", description = "`type`: `storage-unavailable`.")
    @PutMapping
    public UserMeResponse confirm(@AuthenticationPrincipal GatewayPrincipal p,
                                  @Valid @RequestBody AvatarConfirmRequest body) {
        UUID id = requirePerson(p);
        banners.confirm(id, body.key());
        return users.me(id);
    }

    /**
     * Removes the caller's banner.
     *
     * @param p authenticated caller
     */
    @Operation(summary = "Removes the banner",
            description = "204 whether or not there was a banner, so repeating it is safe. "
                    + "If the profile is changed concurrently it answers 409 instead and "
                    + "nothing is removed; repeat the call.")
    @ApiResponse(responseCode = "204", description = "No banner is set any more.")
    @ApiResponse(responseCode = "409", description = "`type`: `banner-conflict` - the profile was changed "
            + "concurrently, so the banner was kept; retry.")
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal GatewayPrincipal p) {
        banners.delete(requirePerson(p));
    }

    /**
     * 403, not 401: the identity is present but of the wrong kind (a service
     * token has no profile banner). Same rule as AvatarController.
     *
     * @param p gateway principal to validate
     * @return identifier of the authenticated person
     */
    private UUID requirePerson(GatewayPrincipal p) {
        if (p == null || !p.isPerson() || p.id() == null) {
            throw ApiException.accessDenied();
        }
        return p.id();
    }
}
