package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * One match of the service-to-service directory search.
 *
 * @param userId the account id
 * @param firstNames given names
 * @param lastNames family names
 * @param fullName given and family names composed
 * @param legajo student number, {@code null} for staff
 * @param email login e-mail
 * @param role global platform role
 * @param accountStatus lifecycle status; search only returns {@code ACTIVE}
 */
// Checkstyle requires one @param per component, exceeding PMD CommentSize.
@SuppressWarnings("PMD.CommentSize")
public record UserDirectoryEntry(
        @JsonProperty("user_id") String userId,
        @JsonProperty("first_names") String firstNames,
        @JsonProperty("last_names") String lastNames,
        @JsonProperty("full_name") String fullName,
        String legajo,
        String email,
        Role role,
        @JsonProperty("account_status") AccountStatus accountStatus) { }
