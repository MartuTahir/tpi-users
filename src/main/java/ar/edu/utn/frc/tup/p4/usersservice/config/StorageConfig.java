package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import software.amazon.awssdk.auth.credentials.AnonymousCredentialsProvider;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URI;

/** The S3 client (internal endpoint) and presigner (public endpoint) for avatars. */
@Configuration(proxyBeanMethods = false)
public class StorageConfig {

    /**
     * @param p storage settings
     * @return the client used for head and delete, against the internal endpoint
     */
    @Bean(destroyMethod = "close")
    public S3Client s3Client(StorageProperties p) {
        return S3Client.builder()
                .endpointOverride(URI.create(p.endpoint()))
                .region(Region.of(p.region()))
                .credentialsProvider(credentials(p))
                .forcePathStyle(true)
                // Garage does not implement the default CRC checksums of newer SDKs.
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                .build();
    }

    /**
     * Signs against the public endpoint: the storage checks the signature
     * against the Host header the browser sends, not the one this service uses.
     *
     * @param p storage settings
     * @return the presigner for browser-facing URLs
     */
    @Bean(destroyMethod = "close")
    public S3Presigner s3Presigner(StorageProperties p) {
        return S3Presigner.builder()
                .endpointOverride(URI.create(p.publicEndpoint()))
                .region(Region.of(p.region()))
                .credentialsProvider(credentials(p))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build();
    }

    /**
     * Signs asset uploads against the endpoint reachable by the calling service.
     *
     * @param p shared storage settings
     * @param assets asset-specific settings
     * @return the service-facing asset presigner
     */
    @Bean(name = "assetsPresigner", destroyMethod = "close")
    @ConditionalOnProperty(name = "users.assets.enabled", havingValue = "true")
    public S3Presigner assetsPresigner(StorageProperties p, AssetProperties assets) {
        return S3Presigner.builder()
                .endpointOverride(URI.create(assets.uploadEndpoint()))
                .region(Region.of(p.region()))
                .credentialsProvider(credentials(p))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build();
    }

    // Without keys the app must still start; AvatarService answers 503 instead.
    private static AwsCredentialsProvider credentials(StorageProperties p) {
        return p.configured()
                ? StaticCredentialsProvider.create(AwsBasicCredentials.create(p.accessKey(), p.secretKey()))
                : AnonymousCredentialsProvider.create();
    }
}
