package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AvatarConfirmRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AvatarUploadRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AvatarUploadResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserMeResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.AvatarService;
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
 * The caller's own profile photo. The image never passes through this
 * service: it is uploaded straight to the object storage with a presigned URL.
 */
@Tag(name = "Avatar", description = "The caller's own profile photo.")
@SecurityRequirement(name = OpenApiConfig.COOKIE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}/me/avatar")
public class AvatarController {

    /** Issues upload URLs and keeps the avatar reference. */
    private final AvatarService avatars;
    /** Builds the {@code /me} response returned after a change. */
    private final UserService users;

    /**
     * @param avatarService avatar application service
     * @param userService user application service
     */
    public AvatarController(AvatarService avatarService, UserService userService) {
        this.avatars = avatarService;
        this.users = userService;
    }

    /**
     * Asks for a presigned URL to upload a new avatar.
     *
     * @param p authenticated caller
     * @param body content type and size of the image
     * @return the URL to PUT to, the object key and its expiry
     */
    @Operation(summary = "Presigned URL to upload an avatar",
            description = "PUT the raw bytes to `url` within 1 minute, with the same "
                    + "`Content-Type` that was requested (it is part of the signature). "
                    + "Then call `PUT /me/avatar` with the `key`. Allowed: image/jpeg, "
                    + "image/png, image/webp, up to 5 MB.")
    @ApiResponse(responseCode = "200", description = "The upload URL, the object key and its expiry.")
    @ApiResponse(responseCode = "400", description = "`type`: `validation` or `invalid-avatar` - "
            + "missing fields, a disallowed content type or a size outside 1 byte - 5 MB.")
    @ApiResponse(responseCode = "503", description = "`type`: `storage-unavailable`.")
    @PostMapping("/upload-url")
    public AvatarUploadResponse uploadUrl(@AuthenticationPrincipal GatewayPrincipal p,
                                          @Valid @RequestBody AvatarUploadRequest body) {
        return avatars.requestUpload(requirePerson(p), body.contentType(), body.size());
    }

    /**
     * Confirms an upload and makes it the caller's avatar.
     *
     * @param p authenticated caller
     * @param body the key returned with the upload URL
     * @return the caller's profile after the change
     */
    @Operation(summary = "Confirms the uploaded avatar",
            description = "Checks the object really is an allowed image of at most 5 MB, "
                    + "saves it as the avatar and removes the previous one. An invalid "
                    + "object is deleted.")
    @ApiResponse(responseCode = "200", description = "The caller's profile with the new `avatar_url`.")
    @ApiResponse(responseCode = "400", description = "`type`: `avatar-not-uploaded` or `invalid-avatar`.")
    @ApiResponse(responseCode = "403", description = "`type`: `access-denied` - the key is not the caller's.")
    @ApiResponse(responseCode = "503", description = "`type`: `storage-unavailable`.")
    @PutMapping
    public UserMeResponse confirm(@AuthenticationPrincipal GatewayPrincipal p,
                                  @Valid @RequestBody AvatarConfirmRequest body) {
        UUID id = requirePerson(p);
        avatars.confirm(id, body.key());
        return users.me(id);
    }

    /**
     * Removes the caller's avatar.
     *
     * @param p authenticated caller
     */
    @Operation(summary = "Removes the avatar",
            description = "204 whether or not there was an avatar, so repeating it is safe. "
                    + "If the profile is changed concurrently it answers 409 instead and "
                    + "nothing is removed; repeat the call.")
    @ApiResponse(responseCode = "204", description = "No avatar is set any more.")
    @ApiResponse(responseCode = "409", description = "`type`: `avatar-conflict` - the profile was changed "
            + "concurrently, so the avatar was kept; retry.")
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal GatewayPrincipal p) {
        avatars.delete(requirePerson(p));
    }

    /**
     * 403, not 401: the identity is present but of the wrong kind (a service
     * token has no profile photo). Same rule as UserProfileDetailsController.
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
