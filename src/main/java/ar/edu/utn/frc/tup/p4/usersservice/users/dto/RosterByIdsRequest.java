package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * Request body for the batch roster lookup by id.
 *
 * @param userIds ids to resolve, between 1 and 500
 */
public record RosterByIdsRequest(
        @JsonProperty("user_ids")
        @NotNull @Size(min = 1, max = RosterByIdsRequest.MAX_IDS) List<@NotNull UUID> userIds) {

    /** Maximum number of ids in a single batch request, same as the lookup by emails. */
    public static final int MAX_IDS = 500;
}
