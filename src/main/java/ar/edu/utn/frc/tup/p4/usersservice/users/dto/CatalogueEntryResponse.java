package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * A permission as the screen that builds packs shows it.
 *
 * @param code the permission code
 * @param label Spanish name
 * @param description Spanish explanation
 * @param labelEn English name, falling back to Spanish
 * @param descriptionEn English explanation, falling back to Spanish
 * @param scope organization or platform
 * @param service the service that declared it
 */
// Javadoc kept whole: each @param needs its own line.
@SuppressWarnings("PMD.CommentSize")
@JsonInclude(JsonInclude.Include.ALWAYS)
public record CatalogueEntryResponse(
        @JsonProperty("code") String code,
        @JsonProperty("label") String label,
        @JsonProperty("description") String description,
        @JsonProperty("label_en") String labelEn,
        @JsonProperty("description_en") String descriptionEn,
        @JsonProperty("scope") String scope,
        @JsonProperty("service") String service) { }
