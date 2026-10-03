package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * Confirms an avatar upload.
 *
 * @param key the object key returned with the upload URL
 */
public record AvatarConfirmRequest(@NotBlank String key) { }
