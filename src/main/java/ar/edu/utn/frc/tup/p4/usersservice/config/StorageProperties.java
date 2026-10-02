package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;
import org.springframework.util.StringUtils;

/**
 * Object storage settings for profile avatars.
 *
 * @param endpoint internal endpoint
 * @param publicEndpoint endpoint used to sign browser URLs
 * @param region signing region
 * @param bucket avatar bucket
 * @param accessKey access key id
 * @param secretKey secret access key
 */
// One @param per component, as in the other properties records.
@SuppressWarnings("PMD.CommentSize")
@ConfigurationProperties(prefix = "users.storage")
public record StorageProperties(String endpoint, @Name("public-endpoint") String publicEndpoint,
                                String region, String bucket,
                                @Name("access-key") String accessKey,
                                @Name("secret-key") String secretKey) {

    /** @return {@code true} when both keys are present; otherwise avatars are disabled */
    public boolean configured() {
        return StringUtils.hasText(accessKey) && StringUtils.hasText(secretKey);
    }
}
