package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/**
 * Organization-specific maximum of trusted devices.
 *
 * @param organizationId organization the setting belongs to
 * @param trustedDevicesMax limit in force: its own value, or else the platform's
 */
public record OrganizationTrustedDevicesSettingResponse(
        @JsonProperty("organization_id") UUID organizationId,
        @JsonProperty("trusted_devices_max") int trustedDevicesMax) { }
