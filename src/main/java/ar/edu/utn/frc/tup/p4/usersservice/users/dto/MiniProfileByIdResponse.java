package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/** A batch mini-profile row; unavailable accounts contain no profile fields. */
@Schema(oneOf = {MiniProfileByIdResponse.Found.class, MiniProfileByIdResponse.NotFound.class})
// The factory and nested record Javadocs exceed PMD's CommentSize cap together.
@SuppressWarnings("PMD.CommentSize")
public sealed interface MiniProfileByIdResponse
        permits MiniProfileByIdResponse.Found, MiniProfileByIdResponse.NotFound {

    /** @return the requested account id */
    String id();

    /** @return whether an active account was found */
    boolean found();

    /**
     * Creates a row for an active account.
     *
     * @param id requested account id
     * @param firstNames given names
     * @param lastNames family names
     * @param githubUsername linked GitHub username, or {@code null}
     * @param avatarUrl presigned one-hour avatar URL, or {@code null}
     * @return a row with all six response keys
     */
    static Found found(String id, String firstNames, String lastNames, String githubUsername, String avatarUrl) {
        return new Found(id, true, firstNames, lastNames, githubUsername, avatarUrl);
    }

    /**
     * Creates an unavailable account row without revealing its state.
     *
     * @param id requested account id
     * @return a row with only the id and found flag
     */
    static NotFound notFound(String id) {
        return new NotFound(id, false);
    }

    /**
     * A found profile row always serializes all six keys, including null optional values.
     *
     * @param id requested account id
     * @param found always {@code true}
     * @param firstNames given names
     * @param lastNames family names
     * @param githubUsername linked GitHub username, or {@code null}
     * @param avatarUrl presigned one-hour avatar URL, or {@code null}
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    @Schema(name = "MiniProfileFound")
    record Found(
            String id,
            boolean found,
            @JsonProperty("first_names") String firstNames,
            @JsonProperty("last_names") String lastNames,
            @JsonProperty("github_username") String githubUsername,
            @JsonProperty("avatar_url") String avatarUrl) implements MiniProfileByIdResponse { }

    /**
     * An unavailable account row contains only its id and false found flag.
     *
     * @param id requested account id
     * @param found always {@code false}
     */
    @Schema(name = "MiniProfileNotFound")
    record NotFound(String id, boolean found) implements MiniProfileByIdResponse { }
}
