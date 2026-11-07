package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.TrustedDeviceLimitProvider;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Body of the trusted-devices setting change. {@code Integer} and not
 * {@code int}: a missing field must be rejected, not read as 0, which would
 * turn the feature off.
 *
 * @param trustedDevicesMax maximum per user; 0 turns the feature off
 */
public record TrustedDevicesSetting(
        @NotNull @Min(TrustedDeviceLimitProvider.MIN) @Max(TrustedDeviceLimitProvider.MAX)
        @JsonProperty("trusted_devices_max") Integer trustedDevicesMax) { }
