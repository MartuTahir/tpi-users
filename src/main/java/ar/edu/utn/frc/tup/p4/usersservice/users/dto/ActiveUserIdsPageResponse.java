package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * A page of ACTIVE, non-deleted account ids, any role (service scope
 * `users.directory.active-ids`) - the base list a mass-notification fan-out
 * (DEC-T15) needs.
 *
 * @param content ids in this page
 * @param page zero-based page index
 * @param size requested page size
 * @param totalElements number of ACTIVE accounts overall
 * @param totalPages number of available pages
 */
@SuppressWarnings("PMD.CommentSize")
public record ActiveUserIdsPageResponse(List<String> content, int page, int size,
                                        @JsonProperty("total_elements") long totalElements,
                                        @JsonProperty("total_pages") int totalPages) { }
