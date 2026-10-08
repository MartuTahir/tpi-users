package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.BatchEmailStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * One classified email row in the batch user roster lookup response.
 *
 * @param userId the user's id when registered, otherwise {@code null}
 * @param email normalized lowercase email, or raw input when {@code INVALID}
 * @param firstName the account holder's first names, or {@code null}
 * @param lastName the account holder's last names, or {@code null}
 * @param fullName composed full name when registered, otherwise {@code null}
 * @param role global platform role when registered, otherwise {@code null}
 * @param accountStatus lifecycle status when registered, otherwise {@code null}
 * @param lastLoginAt latest completed 2FA login instant, or {@code null}
 * @param status classification of the email
 */
// 9-component record: Checkstyle requires one @param per component, exceeding PMD CommentSize.
@SuppressWarnings("PMD.CommentSize")
public record UserBatchResponse(
        @JsonProperty("user_id") String userId,
        String email,
        @JsonProperty("first_name") String firstName,
        @JsonProperty("last_name") String lastName,
        @JsonProperty("full_name") String fullName,
        Role role,
        @JsonProperty("account_status") AccountStatus accountStatus,
        @JsonProperty("last_login_at") Instant lastLoginAt,
        BatchEmailStatus status) {

    /**
     * Builds a non-registered row with all profile fields set to {@code null}.
     *
     * @param email the email string to echo in the response row
     * @param status the non-registered classification status
     * @return the response row with null profile fields
     */
    public static UserBatchResponse nonRegistered(String email, BatchEmailStatus status) {
        return new UserBatchResponse(null, email, null, null, null, null, null, null, status);
    }
}
