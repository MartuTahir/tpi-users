package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * A database-paginated page of the caller's own terms-acceptance history.
 *
 * @param content entries in this page
 * @param page zero-based page index
 * @param size requested page size
 * @param totalElements number of matching events
 * @param totalPages number of available pages
 */
@SuppressWarnings("PMD.CommentSize")
public record MyTermsHistoryPageResponse(List<MyTermsHistoryEntryResponse> content, int page, int size,
                                         @JsonProperty("total_elements") long totalElements,
                                         @JsonProperty("total_pages") int totalPages) {
}
