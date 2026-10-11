package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * One entry of the caller's own login history. It has no IP address on
 * purpose: the raw IP is sensitive and never leaves through this type.
 *
 * @param loggedInAt when the login completed
 * @param userAgent the raw user agent, or {@code null}
 * @param country ISO-3166-1 alpha-2 country, or {@code null}
 * @param city the city, or {@code null}
 */
// Checkstyle requires documentation for each record component, exceeding PMD's comment length cap.
@SuppressWarnings("PMD.CommentSize")
public record OwnAccessHistoryEntryResponse(@JsonProperty("logged_in_at") Instant loggedInAt,
                                            @JsonProperty("user_agent") String userAgent,
                                            String country, String city) { }
