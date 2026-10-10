package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * One row of the batch name lookup. When {@code found} is false only
 * {@code user_id} and {@code found} are serialized.
 *
 * @param userId the requested id, echoed
 * @param found whether a non-deleted account has that id, in any account status;
 *              check {@code account_status} before treating it as usable
 * @param firstNames given names
 * @param lastNames family names
 * @param role global platform role
 * @param accountStatus lifecycle status
 */
// Checkstyle requires one @param per component, exceeding PMD CommentSize.
@SuppressWarnings("PMD.CommentSize")
@JsonInclude(JsonInclude.Include.NON_NULL)
public record UserByIdResponse(
        @JsonProperty("user_id") String userId,
        boolean found,
        @JsonProperty("first_names") String firstNames,
        @JsonProperty("last_names") String lastNames,
        Role role,
        @JsonProperty("account_status") AccountStatus accountStatus) {

    /**
     * @param userId the requested id
     * @return the row for an id that matches no non-deleted account
     */
    public static UserByIdResponse notFound(String userId) {
        return new UserByIdResponse(userId, false, null, null, null, null);
    }
}
