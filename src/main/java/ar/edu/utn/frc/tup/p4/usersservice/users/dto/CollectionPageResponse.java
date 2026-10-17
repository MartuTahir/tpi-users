package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.queries.QueryPaging;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.data.domain.Page;

import java.util.List;

/**
 * @param <T> public item projection
 * @param content filtered items on this page
 * @param page zero-based index
 * @param size bounded page size
 * @param totalElements filtered collection count
 * @param totalPages filtered page count
 */
@SuppressWarnings("PMD.CommentSize") // One tag per record component is required by Checkstyle.
public record CollectionPageResponse<T>(List<T> content, int page, int size,
                                       @JsonProperty("total_elements") long totalElements,
                                       @JsonProperty("total_pages") int totalPages) {
    /**
     * @param <T> public item projection
     * @param result mapped database page
     * @return stable flat page envelope
     */
    public static <T> CollectionPageResponse<T> from(Page<T> result) {
        QueryPaging.requireInRange(result);
        return new CollectionPageResponse<>(result.getContent(), result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages());
    }
}
