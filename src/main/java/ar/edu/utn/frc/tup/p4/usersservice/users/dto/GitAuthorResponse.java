package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * GitHub commit-author identity available to an explicitly scoped service.
 * @param userId id of the users-service account
 * @param githubUsername linked GitHub username, or null when no active link exists
 * @param authorEmail captured primary verified address, or null for an older link
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record GitAuthorResponse(String userId, String githubUsername, String authorEmail) { }
