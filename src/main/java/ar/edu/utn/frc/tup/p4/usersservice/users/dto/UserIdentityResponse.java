package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Identity of one account, so a service can validate a recipient.
 *
 * @param userId the account id
 * @param role global platform role
 * @param accountStatus lifecycle status; the caller decides what is usable
 * @param firstNames given names
 * @param lastNames family names
 * @param fullName given and family names composed
 */
// Checkstyle requires one @param per component, exceeding PMD CommentSize.
@SuppressWarnings("PMD.CommentSize")
public record UserIdentityResponse(
        @JsonProperty("user_id") String userId,
        Role role,
        @JsonProperty("account_status") AccountStatus accountStatus,
        @JsonProperty("first_names") String firstNames,
        @JsonProperty("last_names") String lastNames,
        @JsonProperty("full_name") String fullName) { }
