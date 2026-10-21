package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;

/**
 * Body of {@code POST admin/legal/terms-versions/{id}/schedule}.
 *
 * @param effectiveFrom when the activation job should promote this version
 * @param enforcementDate from when it blocks, or {@code null} to never block
 */
public record ScheduleTermsVersionRequest(
        @NotNull @JsonProperty("effective_from") Instant effectiveFrom,
        @JsonProperty("enforcement_date") Instant enforcementDate) {
}
