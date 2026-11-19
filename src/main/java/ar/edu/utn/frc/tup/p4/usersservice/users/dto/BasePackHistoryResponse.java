package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * One change to a base pack, as the platform screen lists it.
 *
 * @param id audit entry
 * @param packKey the base pack
 * @param code the permission
 * @param action ADDED, REMOVED or SEEDED
 * @param actorId who did it, null for the startup reconciliation
 * @param actorName display name of the actor, null when unknown
 * @param createdAt when
 */
// Javadoc kept whole: each @param needs its own line.
@SuppressWarnings("PMD.CommentSize")
@JsonInclude(JsonInclude.Include.ALWAYS)
public record BasePackHistoryResponse(
        @JsonProperty("id") String id,
        @JsonProperty("pack_key") String packKey,
        @JsonProperty("code") String code,
        @JsonProperty("action") String action,
        @JsonProperty("actor_id") String actorId,
        @JsonProperty("actor_name") String actorName,
        @JsonProperty("created_at") Instant createdAt) { }
