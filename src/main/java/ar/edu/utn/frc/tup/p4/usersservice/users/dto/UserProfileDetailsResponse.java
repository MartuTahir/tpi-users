package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import java.time.Instant;

/**
 * HU #4075 - the caller's extended profile. Defaulted until set (or, for the
 * access timestamps, until the first successful login).
 *
 * @param country ISO-3166-1 alpha-2 code, or {@code null}
 * @param city free-text city, or {@code null}
 * @param timeZone IANA id, or {@code null}
 * @param description free-text short bio, or {@code null}
 * @param emailVisibleToCourse whether the e-mail is exposed to the course
 * @param firstAccessAt first successful login, or {@code null}
 * @param lastAccessAt most recent successful login, or {@code null}
 */
// One @param per record component, unavoidably over PMD's 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public record UserProfileDetailsResponse(String country, String city, String timeZone, String description,
                                        boolean emailVisibleToCourse,
                                        Instant firstAccessAt, Instant lastAccessAt) { }
