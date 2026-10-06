package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

/**
 * Asks for a presigned URL to upload the photo of an invited student, before
 * the account exists.
 *
 * @param token the magic-link token the upload is bound to
 * @param contentType MIME type of the image (image/jpeg, image/png or image/webp)
 * @param size size of the image in bytes, at most 5 MB
 */
public record InvitationAvatarUploadRequest(
        @NotBlank @JsonProperty("token") String token,
        @NotBlank @JsonProperty("content_type") String contentType,
        @Positive long size) {
}
