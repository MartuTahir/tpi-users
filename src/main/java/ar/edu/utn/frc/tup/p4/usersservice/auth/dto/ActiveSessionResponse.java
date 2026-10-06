package ar.edu.utn.frc.tup.p4.usersservice.auth.dto;

import java.time.Instant;

/**
 * One active session shown to its owner.
 * @param id session identifier
 * @param device operating system or device family
 * @param browser browser family
 * @param ipAddress client IP address
 * @param country approximate country code
 * @param city approximate city
 * @param startedAt session creation time
 * @param lastUsedAt latest known use time
 * @param current whether this session made the request
 */
@SuppressWarnings("PMD.CommentSize")
public record ActiveSessionResponse(String id, String device, String browser, String ipAddress,
                                    String country, String city, Instant startedAt,
                                    Instant lastUsedAt, boolean current) {
}
