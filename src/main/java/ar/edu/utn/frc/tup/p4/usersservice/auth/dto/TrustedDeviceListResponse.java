package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * DEC-56: the trusted devices of the caller and the limit that applies to them.
 *
 * @param maxDevices the current limit; 0 means the administrator turned the feature off
 * @param trimmed how many devices this very call discarded because the limit went down
 * @param items the devices, most recently used first
 */
@SuppressWarnings("PMD.CommentSize")
public record TrustedDeviceListResponse(
        @JsonProperty("max_devices") int maxDevices,
        int trimmed,
        List<TrustedDeviceResponse> items) {
}
