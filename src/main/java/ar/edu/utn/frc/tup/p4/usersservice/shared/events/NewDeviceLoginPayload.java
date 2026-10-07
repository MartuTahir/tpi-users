package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

/**
 * Payload of {@code NEW_DEVICE_LOGIN}. Carries no credential material and,
 * deliberately, no IP address: consumers only learn which device and which
 * place the account was used from, and when.
 *
 * @param userId    the account that logged in from a new device or place
 * @param loginAt   when the login completed, ISO-8601
 * @param userAgent the raw User-Agent header, or {@code null}
 * @param country   ISO-3166-1 alpha-2 country derived from the IP, or {@code null}
 * @param city      city derived from the IP, or {@code null}
 */
// One @param per component (checkstyle) unavoidably exceeds PMD's CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public record NewDeviceLoginPayload(String userId, String loginAt, String userAgent,
                                    String country, String city) {
}
