package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** Binding and startup validation of every whitelist expiration setting. */
class WhitelistRequestPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfiguration.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(WhitelistRequestProperties.class)
    static class PropertiesConfiguration { }

    @Test
    void defaultsMatchTheRolloutPolicy() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            WhitelistRequestProperties properties = context.getBean(WhitelistRequestProperties.class);
            assertThat(properties.expirationTtl()).isEqualTo(Duration.ofDays(7));
            assertThat(properties.expirationPollingDelay()).isEqualTo(Duration.ofMinutes(5));
            assertThat(properties.expirationLockTtl()).isEqualTo(Duration.ofMinutes(4));
            assertThat(properties.expirationBatchSize()).isEqualTo(100);
            assertThat(properties.expirationJobEnabled()).isTrue();
        });
    }

    @Test
    void nonDefaultSettingsBind() {
        runner.withPropertyValues(
                "users.whitelist.requests.expiration-ttl=PT2H",
                "users.whitelist.requests.expiration-polling-delay=PT30S",
                "users.whitelist.requests.expiration-lock-ttl=PT20S",
                "users.whitelist.requests.expiration-batch-size=3",
                "users.whitelist.requests.expiration-job-enabled=false").run(context -> {
                    assertThat(context).hasNotFailed();
                    WhitelistRequestProperties properties = context.getBean(WhitelistRequestProperties.class);
                    assertThat(properties.expirationTtl()).isEqualTo(Duration.ofHours(2));
                    assertThat(properties.expirationPollingDelay()).isEqualTo(Duration.ofSeconds(30));
                    assertThat(properties.expirationLockTtl()).isEqualTo(Duration.ofSeconds(20));
                    assertThat(properties.expirationBatchSize()).isEqualTo(3);
                    assertThat(properties.expirationJobEnabled()).isFalse();
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "expiration-ttl=PT0S", "expiration-ttl=-PT1S",
            "expiration-polling-delay=PT0S", "expiration-polling-delay=-PT1S",
            "expiration-lock-ttl=PT0S", "expiration-lock-ttl=-PT1S",
            "expiration-batch-size=0", "expiration-batch-size=-1"
    })
    void nonPositiveSettingsFailStartup(String property) {
        runner.withPropertyValues("users.whitelist.requests." + property)
                .run(context -> assertThat(context).hasFailed());
    }
}
