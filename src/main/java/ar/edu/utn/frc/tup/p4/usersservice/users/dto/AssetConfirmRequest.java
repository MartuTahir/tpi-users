package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import jakarta.validation.constraints.NotBlank;

/** Confirms an asset upload.
 *
 * @param key pending object key returned by the upload-url endpoint
 */
public record AssetConfirmRequest(@NotBlank String key) { }
