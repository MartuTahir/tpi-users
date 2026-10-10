package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * Request body for the batch name lookup by id.
 *
 * @param userIds ids to resolve, between 1 and 200
 */
public record ByIdsRequest(
        @JsonProperty("user_ids")
        @NotNull @Size(min = 1, max = ByIdsRequest.MAX_IDS) List<@NotNull UUID> userIds) {

    /** Maximum number of ids in a single batch request. */
    public static final int MAX_IDS = 200;
}
