package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

/**
 * Asks for a presigned URL to upload a new avatar.
 *
 * @param contentType MIME type of the image (image/jpeg, image/png or image/webp)
 * @param size size of the image in bytes, at most 5 MB
 */
public record AvatarUploadRequest(@NotBlank String contentType, @Positive long size) { }
