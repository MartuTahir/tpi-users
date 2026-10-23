package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * What any signed-in person may see of another account on its profile card.
 * Deliberately has no e-mail (nor its course-visibility flag), legajo, account
 * status, role or access dates: those fields do not exist here, so no caller
 * flag can ever populate them.
 *
 * @param id unique identifier of the user
 * @param publicRef opaque reference of the user, for public URLs instead of the id
 * @param firstNames first name(s) of the user
 * @param lastNames last name(s) of the user
 * @param githubUsername linked GitHub username, if any
 * @param avatarUrl presigned URL to read the avatar (valid for one hour), if any
 * @param bannerUrl presigned URL to read the banner (valid for one hour), if any
 * @param description short free-text bio, if the user wrote one
 * @param country ISO-3166-1 alpha-2 code, if the user set one
 * @param city free-text city, if the user set one
 * @param timeZone IANA time zone id, if the user set one
 * @param workplace free-text workplace, if the user set one
 * @param socialLinks absolute http(s) profile URLs; empty when none are set
 */
// A card is a fixed set of display fields; one @param line each exceeds the CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public record MiniProfileResponse(String id,
                                  @JsonProperty("public_ref") String publicRef,
                                  @JsonProperty("first_names") String firstNames,
                                  @JsonProperty("last_names") String lastNames,
                                  @JsonProperty("github_username") String githubUsername,
                                  @JsonProperty("avatar_url") String avatarUrl,
                                  @JsonProperty("banner_url") String bannerUrl,
                                  String description,
                                  String country,
                                  String city,
                                  @JsonProperty("time_zone") String timeZone,
                                  String workplace,
                                  @JsonProperty("social_links") List<String> socialLinks) { }
