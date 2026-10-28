package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** A page of accounts from the organization user-administration directory.
 * @param items accounts in this page
 * @param page zero-based page index
 * @param size requested page size
 * @param totalElements number of matching accounts
 * @param totalPages number of result pages
 */
@SuppressWarnings("PMD.CommentSize")
public record UserListPageResponse(List<UserListItemResponse> items, int page, int size,
                                  @JsonProperty("total_elements") long totalElements,
                                  @JsonProperty("total_pages") int totalPages) { }
