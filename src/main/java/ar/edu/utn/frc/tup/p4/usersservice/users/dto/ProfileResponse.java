package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

/**
 * Public profile response visible to other students and teachers.
 *
 * @param id unique identifier of the user
 * @param firstNames first name(s) of the user
 * @param lastNames last name(s) of the user
 * @param githubUsername linked GitHub username, if any
 * @param avatarRef reference to the user's avatar image, if any
 */
// DEC-36 - what any classmate sees. No e-mail, no legajo, no status: the
// fields absent here are the decision, not an omission.
@SuppressWarnings("PMD.CommentSize")
public record ProfileResponse(String id, String firstNames, String lastNames,
                             String githubUsername, String avatarRef) { }
