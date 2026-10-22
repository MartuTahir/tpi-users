package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * A database-paginated page of the terms audit log, newest first.
 *
 * @param content entries in this page
 * @param page zero-based page index
 * @param size requested page size
 * @param totalElements number of matching rows
 * @param totalPages number of available pages
 */
@SuppressWarnings("PMD.CommentSize")
public record TermsAuditPageResponse(List<TermsAuditEntryResponse> content, int page, int size,
                                     @JsonProperty("total_elements") long totalElements,
                                     @JsonProperty("total_pages") int totalPages) {
}
