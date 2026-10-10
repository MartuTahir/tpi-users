package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * A database-paginated page of the caller's own login history, newest first.
 *
 * @param content entries in this page
 * @param page zero-based page index
 * @param size requested page size
 * @param totalElements number of active entries
 * @param totalPages number of available pages
 * @param retentionDays days a login is kept before it is purged (#131)
 */
// Checkstyle requires documentation for each record component, exceeding PMD's comment length cap.
@SuppressWarnings("PMD.CommentSize")
public record OwnAccessHistoryPageResponse(List<OwnAccessHistoryEntryResponse> content, int page, int size,
                                           @JsonProperty("total_elements") long totalElements,
                                           @JsonProperty("total_pages") int totalPages,
                                           @JsonProperty("retention_days") long retentionDays) { }
