package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * Row for the ADMIN's user directory. Deactivated accounts appear only when the status filter asks for them.
 * @param id the account's id
 * @param publicRef opaque reference of the account, for public URLs instead of the id
 * @param firstNames the account holder's first names
 * @param lastNames the account holder's last names
 * @param legajo the account holder's student/staff file number
 * @param email the account holder's email
 * @param role the account's role
 * @param accountStatus the account's current status
 * @param createdAt when the account was created
 * @param avatarUrl presigned URL to read the avatar (valid for one hour), if any
 */
// 10-component record: checkstyle requires one @param per component, which
// unavoidably exceeds PMD's 6-line CommentSize cap for a record this wide.
@SuppressWarnings("PMD.CommentSize")
public record UserListItemResponse(String id,
                                   @JsonProperty("public_ref") String publicRef,
                                   @JsonProperty("first_names") String firstNames,
                                   @JsonProperty("last_names") String lastNames,
                                   String legajo, String email, Role role,
                                   @JsonProperty("account_status") AccountStatus accountStatus,
                                   @JsonProperty("created_at") Instant createdAt,
                                   @JsonProperty("avatar_url") String avatarUrl) { }
