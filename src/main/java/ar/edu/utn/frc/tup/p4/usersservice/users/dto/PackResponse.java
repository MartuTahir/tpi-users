package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * A pack with its permissions.
 *
 * @param id the pack
 * @param key short key, unique inside its organization
 * @param name display name
 * @param description description, possibly null
 * @param kind SYSTEM or CUSTOM
 * @param holderKind ORGANIZATION or PLATFORM
 * @param organizationId owning organization, null for a system pack
 * @param copiedFromPackId pack it was copied from, possibly null
 * @param permissions its permission codes, sorted
 */
// Javadoc kept whole: each @param needs its own line.
@SuppressWarnings("PMD.CommentSize")
@JsonInclude(JsonInclude.Include.ALWAYS)
public record PackResponse(
        @JsonProperty("id") String id,
        @JsonProperty("key") String key,
        @JsonProperty("name") String name,
        @JsonProperty("description") String description,
        @JsonProperty("kind") String kind,
        @JsonProperty("holder_kind") String holderKind,
        @JsonProperty("organization_id") String organizationId,
        @JsonProperty("copied_from_pack_id") String copiedFromPackId,
        @JsonProperty("permissions") List<String> permissions) { }
