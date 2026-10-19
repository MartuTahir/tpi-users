package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

/**
 * Body of {@code PATCH admin/legal/settings} (DEC-T12).
 *
 * @param minDaysBetweenVersions the new cooldown between versions, in days
 * @param fallbackLocale the new fallback locale
 */
public record UpdateLegalSettingsRequest(
        @Min(0) @JsonProperty("min_days_between_versions") int minDaysBetweenVersions,
        @NotBlank @JsonProperty("fallback_locale") String fallbackLocale) {
}
