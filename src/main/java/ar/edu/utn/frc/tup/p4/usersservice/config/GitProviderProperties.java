package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

import java.time.Duration;

/**
 * Configuration properties for GitHub OAuth provider integration.
 * Empty credentials disable the provider per DEC-GL-05.
 *
 * @param enabled whether the GitHub provider integration is active
 * @param clientId client id registered with GitHub OAuth
 * @param clientSecret client secret registered with GitHub OAuth
 * @param redirectUri callback URI registered with GitHub OAuth
 * @param scope OAuth scopes requested during authorization
 * @param stateTtl time-to-live for OAuth state tokens
 */
@ConfigurationProperties(prefix = "users.git-providers.github")
@SuppressWarnings("PMD.CommentSize")
public record GitProviderProperties(
        boolean enabled,
        @Name("client-id") String clientId,
        @Name("client-secret") String clientSecret,
        @Name("redirect-uri") String redirectUri,
        String scope,
        @Name("state-ttl") Duration stateTtl) {

    /**
     * Condition expression that activates GitHub linking (DEC-GL-05).
     * Requires enabled flag to be true and a non-empty client-id.
     */
    public static final String ACTIVE_CONDITION =
            "${users.git-providers.github.enabled:false} "
            + "and '${users.git-providers.github.client-id:}'.length() > 0";
}
