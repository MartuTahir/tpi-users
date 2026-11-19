package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * Another account's profile. The base fields are what any PROFESSOR or
 * GESTOR sees; {@code email}, {@code accountStatus}, {@code role} and
 * {@code createdAt} are populated only for an ADMIN caller. {@code legajo} is
 * populated for an ADMIN or for a service caller authorized with
 * {@code users.legajo.read} and is {@code null} otherwise.
 *
 * @param id unique identifier of the user
 * @param publicRef opaque reference of the user, for public URLs instead of the id
 * @param firstNames first name(s) of the user
 * @param lastNames last name(s) of the user
 * @param githubUsername linked GitHub username, if any
 * @param avatarRef reference to the user's avatar image, if any
 * @param avatarUrl presigned URL to read the avatar (valid for one hour), if any
 * @param email the account email, ADMIN only
 * @param legajo the student/staff file number, ADMIN or authorized service only
 * @param accountStatus the account's lifecycle status, ADMIN only
 * @param role the account's role, ADMIN only
 * @param createdAt when the account was created, ADMIN only
 */
// DEC-36 - what any classmate sees. No e-mail, no legajo, no status, no
// role, no creation date by default: the ADMIN-only fields are populated by
// the service, never by a caller-supplied flag.
@SuppressWarnings("PMD.CommentSize")
public record ProfileResponse(String id,
                             @JsonProperty("public_ref") String publicRef,
                             @JsonProperty("first_names") String firstNames,
                             @JsonProperty("last_names") String lastNames,
                             @JsonProperty("github_username") String githubUsername,
                             @JsonProperty("avatar_ref") String avatarRef,
                             @JsonProperty("avatar_url") String avatarUrl,
                             String email, String legajo,
                             @JsonProperty("account_status") AccountStatus accountStatus,
                             Role role,
                             @JsonProperty("created_at") Instant createdAt) { }
