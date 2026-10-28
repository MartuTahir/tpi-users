package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

/**
 * @param token invitation token for the upload
 * @param contentType image MIME type
 * @param size image size in bytes
 * @param organizationSlug organization selected by the entry URL
 */
public record InvitationAvatarUploadRequest(
        @NotBlank @JsonProperty("token") String token,
        @NotBlank @JsonProperty("content_type") String contentType,
        @Positive long size,
        @NotBlank @JsonProperty("organization_slug") String organizationSlug) {
    /** Preserves the platform request constructor for legacy callers.
     *
     * @param legacyToken invitation token from the URL fragment
     * @param legacyContentType image MIME type
     * @param legacySize image size in bytes
     */
    public InvitationAvatarUploadRequest(String legacyToken, String legacyContentType, long legacySize) {
        this(legacyToken, legacyContentType, legacySize, null);
    }
}
