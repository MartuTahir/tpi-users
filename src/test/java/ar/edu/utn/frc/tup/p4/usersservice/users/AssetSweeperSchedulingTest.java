package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.config.AssetProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.StorageProperties;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.AssetSweeper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import software.amazon.awssdk.services.s3.S3Client;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** The sweeper is registered only when both asset gates are enabled. */
class AssetSweeperSchedulingTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Config.class)
            .withPropertyValues(
                    "users.assets.bucket=users-assets", "users.assets.upload-endpoint=http://garage:3900",
                    "users.assets.max-size-bytes=1024", "users.assets.allowed-content-types=image/png",
                    "users.assets.upload-ttl=PT1M", "users.assets.max-concurrent-confirms=2",
                    "users.assets.temp-dir=/tmp", "users.assets.pending-retention=PT24H",
                    "users.assets.sweep-batch=10", "users.assets.sweep-max-duration=PT30S",
                    "users.assets.sweep-interval=PT10M",
                    "users.storage.endpoint=http://garage:3900", "users.storage.public-endpoint=http://garage:3900",
                    "users.storage.region=garage", "users.storage.bucket=users-avatars",
                    "users.storage.access-key=a", "users.storage.secret-key=s");

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @EnableConfigurationProperties({AssetProperties.class, StorageProperties.class})
    @Import(AssetSweeper.class)
    static class Config {
        @Bean
        Clock clock() {
            return Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC);
        }

        @Bean
        S3Client s3() {
            return mock(S3Client.class);
        }
    }

    @Test
    void enabledGatesRegisterOneScheduledTask() {
        runner.withPropertyValues("users.assets.enabled=true", "users.assets.sweep-enabled=true")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(AssetSweeper.class);
                    assertThat(context.getBean(ScheduledAnnotationBeanPostProcessor.class)
                            .getScheduledTasks()).hasSize(1);
                });
    }

    @Test
    void closedGateOrDisabledSweepRegistersNothing() {
        runner.withPropertyValues("users.assets.enabled=false", "users.assets.sweep-enabled=true")
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AssetSweeper.class));
        runner.withPropertyValues("users.assets.enabled=true", "users.assets.sweep-enabled=false")
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AssetSweeper.class));
    }
}
