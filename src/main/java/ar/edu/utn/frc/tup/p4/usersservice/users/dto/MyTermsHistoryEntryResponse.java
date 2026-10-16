package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsAcceptanceEventType;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * One ACCEPTED/REVOKED event of the caller's own terms history (DEC-T13).
 *
 * @param versionCode the version the event concerns
 * @param eventType whether this event accepted or revoked the version
 * @param occurredAt when the event happened
 */
public record MyTermsHistoryEntryResponse(
        @JsonProperty("version_code") String versionCode,
        @JsonProperty("event_type") TermsAcceptanceEventType eventType,
        @JsonProperty("occurred_at") Instant occurredAt) {
}
