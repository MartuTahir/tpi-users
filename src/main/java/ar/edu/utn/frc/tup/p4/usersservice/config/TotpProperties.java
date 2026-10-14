package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.bind.Name;

/**
 * TOTP second-factor settings, bound from {@code users.totp}. The code length
 * and the 30 s step are fixed by the algorithm, so they are not settings.
 *
 * @param encryptionKey base64 of the 32 bytes that encrypt the stored secrets
 * @param issuer the name an authenticator app shows for the account
 * @param windowSteps how many 30 s steps around now a code may fall in
 */
@ConfigurationProperties(prefix = "users.totp")
public record TotpProperties(
        @Name("encryption-key") String encryptionKey,
        @DefaultValue("UTN FRC TUP") String issuer,
        @Name("window-steps") @DefaultValue("1") int windowSteps) {

    /**
     * Describes the settings without the key, so a log line or a debugger
     * never prints it.
     *
     * @return the issuer and the window, and nothing secret
     */
    @Override
    public String toString() {
        return "TotpProperties[issuer=" + issuer + ", windowSteps=" + windowSteps + "]";
    }
}
