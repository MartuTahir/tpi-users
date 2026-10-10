package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * A presigned upload bound to an invitation token.
 *
 * @param url where to PUT the image bytes
 * @param key the object key to send back with the registration
 * @param expiresAt when the URL stops working
 */
public record InvitationAvatarUploadResponse(
        String url,
        String key,
        @JsonProperty("expires_at") Instant expiresAt) {
}
