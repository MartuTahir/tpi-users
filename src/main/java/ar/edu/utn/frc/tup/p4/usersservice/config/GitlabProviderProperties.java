package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

/**
 * @param enabled kill switch, with a non-empty client id
 * @param clientId application id
 * @param clientSecret application secret, never logged
 * @param redirectUri callback registered on the app
 * @param scope requested scopes, read_user when empty
 * @param baseUrl GitLab instance, gitlab.com when empty
 */
@ConfigurationProperties(prefix = "users.git-providers.gitlab")
public record GitlabProviderProperties(
        boolean enabled,
        @Name("client-id") String clientId,
        @Name("client-secret") String clientSecret,
        @Name("redirect-uri") String redirectUri,
        String scope,
        @Name("base-url") String baseUrl) {

    /**
     * Activates linking when the flag is on and a client id is set.
     */
    public static final String ACTIVE_CONDITION =
            "${users.git-providers.gitlab.enabled:false} "
            + "and '${users.git-providers.gitlab.client-id:}'.length() > 0";
}
