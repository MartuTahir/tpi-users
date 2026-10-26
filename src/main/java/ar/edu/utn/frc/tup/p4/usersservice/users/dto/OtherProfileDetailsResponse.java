package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;

/**
 * The extended profile of another account, scoped to who asks. The optional
 * profile data is the same for every caller allowed in; {@code email},
 * {@code firstAccessAt} and {@code lastAccessAt} are {@code null} unless the
 * caller's role may see them, so a client draws what arrives and decides nothing.
 *
 * @param country ISO-3166-1 alpha-2 code, or {@code null}
 * @param city free-text city, or {@code null}
 * @param timeZone IANA id, or {@code null}
 * @param description free-text short bio, or {@code null}
 * @param workplace free-text workplace, or {@code null}
 * @param socialLinks absolute profile URLs; empty when none are set
 * @param emailVisibleToCourse whether the person lets the course see their e-mail
 * @param email the account e-mail: ADMIN always, GESTOR only when it is visible, else {@code null}
 * @param firstAccessAt first successful login, ADMIN only, else {@code null}
 * @param lastAccessAt most recent successful login, ADMIN only, else {@code null}
 */
// One @param per record component, unavoidably over PMD's 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public record OtherProfileDetailsResponse(String country, String city,
                                          @JsonProperty("time_zone") String timeZone,
                                          String description, String workplace,
                                          @JsonProperty("social_links") List<String> socialLinks,
                                          @JsonProperty("email_visible_to_course") boolean emailVisibleToCourse,
                                          String email,
                                          @JsonProperty("first_access_at") Instant firstAccessAt,
                                          @JsonProperty("last_access_at") Instant lastAccessAt) { }
