package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.time.Instant;

/**
 * Body of {@code POST admin/legal/terms-versions/{id}/schedule}.
 *
 * @param effectiveFrom when the activation job should promote this version
 * @param enforcementDate from when it blocks, or {@code null} to never block
 * @param versionCode the code it goes out under ({@code vX.Y.Z}); needed when
 *        the draft has none, and may replace one a cancelled launch left
 */
public record ScheduleTermsVersionRequest(
        @NotNull @JsonProperty("effective_from") Instant effectiveFrom,
        @JsonProperty("enforcement_date") Instant enforcementDate,
        @Pattern(regexp = "^$|^v\\d\\.\\d\\.\\d{1,2}$", message = "versionCode must be in the vX.Y.Z format")
        @JsonProperty("version_code") String versionCode) {

    /**
     * Schedules under the code the draft already has.
     *
     * @param from when the activation job should promote this version
     * @param blockingFrom from when it blocks, or {@code null} to never block
     */
    public ScheduleTermsVersionRequest(Instant from, Instant blockingFrom) {
        this(from, blockingFrom, null);
    }
}
