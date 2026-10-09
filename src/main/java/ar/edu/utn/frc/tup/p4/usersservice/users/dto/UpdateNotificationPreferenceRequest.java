package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import jakarta.validation.constraints.NotNull;

/** Request body for changing one notification preference.
 * @param enabled requested delivery setting
 */
public record UpdateNotificationPreferenceRequest(@NotNull Boolean enabled) { }
