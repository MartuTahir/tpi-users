package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * GitHub commit-author identity available to an explicitly scoped service.
 * @param userId id of the users-service account
 * @param githubUsername linked GitHub username, or null when no active link exists
 * @param authorEmail captured primary verified address, or null for an older link
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record GitAuthorResponse(
        @JsonProperty("user_id") String userId,
        @JsonProperty("github_username") String githubUsername,
        @JsonProperty("author_email") String authorEmail) { }
