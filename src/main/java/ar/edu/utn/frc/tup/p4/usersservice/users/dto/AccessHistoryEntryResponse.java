package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * One entry of a user's login history.
 *
 * @param loggedInAt when the login completed
 * @param ipAddress the client IP address
 * @param userAgent the raw user agent, or {@code null}
 * @param country ISO-3166-1 alpha-2 country, or {@code null}
 * @param city the city, or {@code null}
 */
// Checkstyle requires documentation for each record component, exceeding PMD's comment length cap.
@SuppressWarnings("PMD.CommentSize")
public record AccessHistoryEntryResponse(@JsonProperty("logged_in_at") Instant loggedInAt,
                                         @JsonProperty("ip_address") String ipAddress,
                                         @JsonProperty("user_agent") String userAgent,
                                         String country, String city) { }
