package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** Page of organizations visible to a platform operator.
 * @param items organizations on this page
 * @param page zero-based page index
 * @param size requested page size
 * @param totalElements total organizations
 * @param totalPages total available pages
 */
@SuppressWarnings("PMD.CommentSize")
public record PlatformOrganizationPageResponse(
        @JsonProperty("items") List<PlatformOrganizationResponse> items,
        @JsonProperty("page") int page,
        @JsonProperty("size") int size,
        @JsonProperty("total_elements") long totalElements,
        @JsonProperty("total_pages") int totalPages) {

}
