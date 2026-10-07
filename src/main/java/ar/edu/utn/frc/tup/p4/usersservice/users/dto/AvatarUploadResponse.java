package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * A presigned upload.
 *
 * @param url where to PUT the image bytes
 * @param key the object key to send back when confirming
 * @param expiresAt when the URL stops working
 */
public record AvatarUploadResponse(String url, String key,
                                   @JsonProperty("expires_at") Instant expiresAt) { }
