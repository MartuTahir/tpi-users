package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

/** Asks for a presigned URL to upload an asset.
 *
 * @param contentType requested media type
 * @param size requested byte count
 */
public record AssetUploadRequest(@NotBlank String contentType, @Positive long size) { }
