package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Response of {@code GET admin/legal/settings} (DEC-T12).
 *
 * @param minDaysBetweenVersions the configured cooldown between published versions
 * @param fallbackLocale the configured fallback locale
 */
public record LegalSettingsResponse(
        @JsonProperty("min_days_between_versions") int minDaysBetweenVersions,
        @JsonProperty("fallback_locale") String fallbackLocale) {
}
