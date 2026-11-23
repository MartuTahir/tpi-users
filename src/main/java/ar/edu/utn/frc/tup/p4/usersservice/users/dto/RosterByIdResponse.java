package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * One row of the batch roster lookup by id. When {@code found} is false only
 * {@code user_id} and {@code found} are serialized.
 *
 * @param userId the requested id, echoed
 * @param found whether a non-deleted account of the organization has that id, in any
 *              account status; check {@code account_status} before treating it as usable
 * @param firstNames given names
 * @param lastNames family names
 * @param email the account's institutional email, lowercase
 * @param role global platform role
 * @param accountStatus lifecycle status
 * @param legajo the account's student number, absent when it has none
 */
// Checkstyle requires one @param per component, exceeding PMD CommentSize.
@SuppressWarnings("PMD.CommentSize")
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RosterByIdResponse(
        @JsonProperty("user_id") String userId,
        boolean found,
        @JsonProperty("first_names") String firstNames,
        @JsonProperty("last_names") String lastNames,
        String email,
        Role role,
        @JsonProperty("account_status") AccountStatus accountStatus,
        String legajo) {

    /**
     * @param userId the requested id
     * @return the row for an id that matches no non-deleted account of the organization
     */
    public static RosterByIdResponse notFound(String userId) {
        return new RosterByIdResponse(userId, false, null, null, null, null, null, null);
    }
}
