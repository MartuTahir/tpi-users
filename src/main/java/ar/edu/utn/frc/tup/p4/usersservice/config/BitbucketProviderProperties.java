package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

/**
 * Bitbucket Cloud OAuth. Permissions live on the consumer, not a scope.
 *
 * @param enabled kill switch, together with a non-empty client id
 * @param clientId consumer key
 * @param clientSecret consumer secret, never logged
 * @param redirectUri callback registered on the consumer
 */
@ConfigurationProperties(prefix = "users.git-providers.bitbucket")
public record BitbucketProviderProperties(
        boolean enabled,
        @Name("client-id") String clientId,
        @Name("client-secret") String clientSecret,
        @Name("redirect-uri") String redirectUri) {

    /**
     * Activates linking when the flag is on and a client id is set.
     */
    public static final String ACTIVE_CONDITION =
            "${users.git-providers.bitbucket.enabled:false} "
            + "and '${users.git-providers.bitbucket.client-id:}'.length() > 0";
}
