package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

/** Asks for a presigned URL to upload an asset.
 *
 * @param contentType requested media type
 * @param size requested byte count
 */
public record AssetUploadRequest(@NotBlank @JsonProperty("content_type") String contentType,
                                 @Positive @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long size) { }
