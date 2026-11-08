package ar.edu.utn.frc.tup.p4.privacy.wire;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Standard envelope of every event on {@code privacy.events}. Names and
 * snake_case are fixed by the contract; nothing here carries a name, e-mail
 * or student number, only ids, codes and counts.
 *
 * @param eventId        unique id; consumers deduplicate by it
 * @param eventType      one of {@link PrivacyEventTypes}
 * @param eventVersion   payload version, 1 for now
 * @param timestamp      ISO-8601 instant
 * @param producer       emitting service, e.g. users-service
 * @param organizationId organization, or null for platform accounts
 * @param payload        the typed payload
 * @param <T>            payload type
 */
public record PrivacyEnvelope<T>(
        @JsonProperty("event_id") String eventId,
        @JsonProperty("event_type") String eventType,
        @JsonProperty("event_version") int eventVersion,
        String timestamp,
        String producer,
        @JsonProperty("organization_id") String organizationId,
        T payload) {
}
