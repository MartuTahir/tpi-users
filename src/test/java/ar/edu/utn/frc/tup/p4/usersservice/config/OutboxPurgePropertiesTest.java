package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** Binding and validation of the users.outbox.purge properties (#9813). */
class OutboxPurgePropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Enable.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(OutboxPurgeProperties.class)
    static class Enable { }

    @Test
    void defaultsBindWithoutAnyConfiguredKey() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            OutboxPurgeProperties properties = context.getBean(OutboxPurgeProperties.class);
            assertThat(properties.enabled()).isTrue();
            assertThat(properties.retention()).isEqualTo(Duration.ofDays(7));
            assertThat(properties.interval()).isEqualTo(Duration.ofHours(1));
            assertThat(properties.batchSize()).isEqualTo(500);
            assertThat(properties.maxBatchesPerRun()).isEqualTo(100);
            assertThat(properties.lockTtl()).isEqualTo(Duration.ofMinutes(5));
        });
    }

    @Test
    void everythingIsConfigurableWithoutCode() {
        runner.withPropertyValues(
                        "users.outbox.purge.enabled=false",
                        "users.outbox.purge.retention=P2D",
                        "users.outbox.purge.interval=PT30M",
                        "users.outbox.purge.batch-size=5000",
                        "users.outbox.purge.max-batches-per-run=7",
                        "users.outbox.purge.lock-ttl=PT1S")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    OutboxPurgeProperties properties = context.getBean(OutboxPurgeProperties.class);
                    assertThat(properties.enabled()).isFalse();
                    assertThat(properties.retention()).isEqualTo(Duration.ofDays(2));
                    assertThat(properties.interval()).isEqualTo(Duration.ofMinutes(30));
                    assertThat(properties.batchSize()).isEqualTo(5000);
                    assertThat(properties.maxBatchesPerRun()).isEqualTo(7);
                    assertThat(properties.lockTtl()).isEqualTo(Duration.ofSeconds(1));
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "users.outbox.purge.retention=PT0S",
        "users.outbox.purge.retention=-PT1H",
        "users.outbox.purge.retention=PT59M",
        "users.outbox.purge.interval=PT0S",
        "users.outbox.purge.batch-size=0",
        "users.outbox.purge.batch-size=5001",
        "users.outbox.purge.max-batches-per-run=0",
        "users.outbox.purge.max-batches-per-run=-1",
        "users.outbox.purge.lock-ttl=PT0S",
        "users.outbox.purge.lock-ttl=PT0.5S"
    })
    void anInvalidValueFailsBinding(String property) {
        runner.withPropertyValues(property)
                .run(context -> assertThat(context.getStartupFailure()).isNotNull());
    }
}
