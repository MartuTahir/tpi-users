package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import java.time.Instant;

/** A presigned asset upload.
 *
 * @param url URL where the caller uploads the bytes
 * @param key pending object key used for confirmation
 * @param expiresAt URL expiration instant
 */
public record AssetUploadResponse(String url, String key, Instant expiresAt) { }
