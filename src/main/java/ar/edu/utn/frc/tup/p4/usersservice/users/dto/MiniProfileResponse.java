package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * What any signed-in person may see of another account on its profile card.
 * Deliberately has no e-mail, legajo, account status, role or access dates:
 * those fields do not exist here, so no caller flag can ever populate them.
 *
 * @param id unique identifier of the user
 * @param firstNames first name(s) of the user
 * @param lastNames last name(s) of the user
 * @param githubUsername linked GitHub username, if any
 * @param avatarRef reference to the user's avatar image, if any
 * @param avatarUrl presigned URL to read the avatar (valid for one hour), if any
 * @param bannerRef reference to the user's banner image, if any
 * @param bannerUrl presigned URL to read the banner (valid for one hour), if any
 * @param description short free-text bio, if the user wrote one
 */
// A card is a fixed set of display fields; one @param line each exceeds the CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public record MiniProfileResponse(String id,
                                  @JsonProperty("first_names") String firstNames,
                                  @JsonProperty("last_names") String lastNames,
                                  @JsonProperty("github_username") String githubUsername,
                                  @JsonProperty("avatar_ref") String avatarRef,
                                  @JsonProperty("avatar_url") String avatarUrl,
                                  @JsonProperty("banner_ref") String bannerRef,
                                  @JsonProperty("banner_url") String bannerUrl,
                                  String description) { }
