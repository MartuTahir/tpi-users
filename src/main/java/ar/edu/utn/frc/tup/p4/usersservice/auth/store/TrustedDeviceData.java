package ar.edu.utn.frc.tup.p4.usersservice.auth.store;

/**
 * DEC-56: one trusted device of one user, as kept in Redis. Times are epoch milliseconds so
 * the Lua scripts can compare them without parsing dates. The raw user agent is not kept,
 * and neither is the token: only its SHA-256.
 *
 * @param id random identifier of the device, safe to show to its owner
 * @param tokenHash SHA-256 (Base64url) of the current cookie token
 * @param tokenIssuedAt when the current token was issued; a mass revocation after it voids it
 * @param device the family of the machine, e.g. {@code Windows}
 * @param browser the browser, e.g. {@code Chrome}
 * @param osFamily operating system compared on every use; a different one is not honoured
 * @param ipAddress the address the device was trusted from
 * @param country approximate country code of that address
 * @param city approximate city of that address
 * @param createdAt when the device was trusted
 * @param lastUsedAt latest successful use; it ranks the devices when the limit is exceeded
 * @param name optional label the owner gave the device; {@code null} when it has none
 * @param epoch authority snapshot at second-factor verification
 */
@SuppressWarnings("PMD.CommentSize")
public record TrustedDeviceData(String id, String tokenHash, long tokenIssuedAt, String device,
                                String browser, String osFamily, String ipAddress, String country,
                                String city, long createdAt, long lastUsedAt, String name, long epoch) {
}
