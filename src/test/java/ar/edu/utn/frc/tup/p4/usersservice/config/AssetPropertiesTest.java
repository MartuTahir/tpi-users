package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** Binding and validation of users.assets properties. */
class AssetPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Enable.class)
            .withPropertyValues(
                    "users.assets.enabled=true", "users.assets.bucket=users-assets",
                    "users.assets.upload-endpoint=http://garage:3900", "users.assets.max-size-bytes=16777216",
                    "users.assets.allowed-content-types=image/jpeg,image/png,image/webp,model/gltf-binary",
                    "users.assets.upload-ttl=PT1M", "users.assets.max-concurrent-confirms=4",
                    "users.assets.temp-dir=/tmp", "users.assets.pending-retention=PT24H",
                    "users.assets.sweep-enabled=true", "users.assets.sweep-batch=500",
                    "users.assets.sweep-max-duration=PT30S");

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AssetProperties.class)
    static class Enable { }

    @Test
    void bindsEveryAssetSetting() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            AssetProperties properties = context.getBean(AssetProperties.class);
            assertThat(properties.enabled()).isTrue();
            assertThat(properties.bucket()).isEqualTo("users-assets");
            assertThat(properties.uploadEndpoint()).isEqualTo("http://garage:3900");
            assertThat(properties.maxSizeBytes()).isEqualTo(16L * 1024 * 1024);
            assertThat(properties.allowedContentTypes())
                    .containsExactly("image/jpeg", "image/png", "image/webp", "model/gltf-binary");
            assertThat(properties.uploadTtl()).isEqualTo(Duration.ofMinutes(1));
            assertThat(properties.pendingRetention()).isEqualTo(Duration.ofHours(24));
            assertThat(properties.sweepBatch()).isEqualTo(500);
            assertThat(properties.sweepMaxDuration()).isEqualTo(Duration.ofSeconds(30));
        });
    }

    @Test
    void invalidAllowListSizeAndConcurrencyFailBinding() {
        runner.withPropertyValues("users.assets.allowed-content-types=")
                .run(context -> assertThat(context.getStartupFailure()).isNotNull());
        runner.withPropertyValues("users.assets.max-size-bytes=0")
                .run(context -> assertThat(context.getStartupFailure()).isNotNull());
        runner.withPropertyValues("users.assets.max-concurrent-confirms=0")
                .run(context -> assertThat(context.getStartupFailure()).isNotNull());
    }
}
