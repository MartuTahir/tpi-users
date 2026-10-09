package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.bind.Name;

/**
 * Google sign-in settings, bound from {@code users.google}. The client id comes
 * from configuration, never from the code or the repository. While it is blank
 * the service starts normally and the Google routes answer
 * {@code google-unavailable}.
 *
 * @param clientId the OAuth client id the Google token must have been issued for
 */
@ConfigurationProperties(prefix = "users.google")
public record GoogleProperties(@Name("client-id") @DefaultValue("") String clientId) {

    /**
     * Whether Google sign-in is configured.
     *
     * @return {@code true} when a client id is set
     */
    public boolean configured() {
        return clientId != null && !clientId.isBlank();
    }
}
