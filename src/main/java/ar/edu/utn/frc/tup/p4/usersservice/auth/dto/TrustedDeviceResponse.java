package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * DEC-56: one trusted device, as its owner sees it. Never the token, its hash or the raw
 * user agent.
 *
 * @param id identifier to revoke it with
 * @param name label the owner gave it, or {@code null}
 * @param device family of the machine
 * @param browser browser name
 * @param ipAddress address it was trusted from
 * @param country approximate country code of that address
 * @param city approximate city of that address
 * @param createdAt when it was trusted
 * @param lastUsedAt latest successful use
 * @param current whether this is the browser making the request
 */
@SuppressWarnings("PMD.CommentSize")
public record TrustedDeviceResponse(
        String id,
        String name,
        String device,
        String browser,
        @JsonProperty("ip_address") String ipAddress,
        String country,
        String city,
        @JsonProperty("created_at") Instant createdAt,
        @JsonProperty("last_used_at") Instant lastUsedAt,
        boolean current) {
}
