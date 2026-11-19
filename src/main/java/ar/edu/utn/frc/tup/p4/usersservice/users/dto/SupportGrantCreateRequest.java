package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/** Request to create a time-limited support grant.
 *
 * @param platformUserId platform account receiving the grant
 * @param organizationId organization the platform account may access
 * @param reason required operational reason for audit
 * @param expiresInSeconds requested lifetime, from one second to eight hours
 */
public record SupportGrantCreateRequest(
        @JsonProperty("platform_user_id") @NotNull(message = "El usuario de plataforma es obligatorio.")
        UUID platformUserId,
        @JsonProperty("organization_id") @NotNull(message = "La organización es obligatoria.") UUID organizationId,
        @JsonProperty("reason") @NotBlank(message = "El motivo es obligatorio.")
        @Size(max = SupportGrantCreateRequest.MAX_REASON_LENGTH,
                message = "El motivo no puede superar los 1000 caracteres.") String reason,
        @JsonProperty("expires_in_seconds") @Min(value = 1, message = "La vigencia mínima es de un segundo.")
        @Max(value = SupportGrantCreateRequest.MAX_LIFETIME_SECONDS,
                message = "La vigencia máxima es de ocho horas.")
        long expiresInSeconds) {

    /** Maximum reason size accepted by the grant API. */
    private static final int MAX_REASON_LENGTH = 1000;
    /** Eight-hour lifetime limit expressed in seconds. */
    private static final long MAX_LIFETIME_SECONDS = 28_800;
}
