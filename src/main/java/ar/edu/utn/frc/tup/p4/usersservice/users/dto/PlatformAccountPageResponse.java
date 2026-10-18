package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Page of platform account records.
 *
 * @param items accounts in this page
 * @param page zero-based page index
 * @param size page size
 * @param totalElements total number of platform accounts
 * @param totalPages total number of result pages
 */
@SuppressWarnings("PMD.CommentSize")
public record PlatformAccountPageResponse(
        @JsonProperty("items") List<PlatformAccountResponse> items,
        @JsonProperty("page") int page,
        @JsonProperty("size") int size,
        @JsonProperty("total_elements") long totalElements,
        @JsonProperty("total_pages") int totalPages) { }
