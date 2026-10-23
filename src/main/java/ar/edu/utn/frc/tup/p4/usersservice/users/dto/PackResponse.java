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
 * @param nameEs factory pack name in Spanish
 * @param nameEn factory pack name in English
 * @param descriptionEs factory pack description in Spanish
 * @param descriptionEn factory pack description in English
 * @param defaultForRole role whose new accounts receive this pack
 * @param customized whether the caller's organization overrides this system pack, null for other packs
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
        @JsonProperty("permissions") List<String> permissions,
        @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("name_es") String nameEs,
        @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("name_en") String nameEn,
        @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("description_es") String descriptionEs,
        @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("description_en") String descriptionEn,
        @JsonProperty("default_for_role") String defaultForRole,
        @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("customized") Boolean customized) { }
