package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** Binding and validation of users.login-history properties (#131). */
class LoginHistoryPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Enable.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(LoginHistoryProperties.class)
    static class Enable { }

    @Test
    void defaultsKeepThirtyDaysAndPurgeDaily() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            LoginHistoryProperties properties = context.getBean(LoginHistoryProperties.class);
            assertThat(properties.retention()).isEqualTo(Duration.ofDays(30));
            assertThat(properties.retentionDays()).isEqualTo(30);
            assertThat(properties.purgeInterval()).isEqualTo(Duration.ofHours(24));
            assertThat(properties.purgeBatchSize()).isEqualTo(1000);
            assertThat(properties.purgeEnabled()).isTrue();
        });
    }

    @Test
    void retentionIsConfigurableWithoutCode() {
        runner.withPropertyValues("users.login-history.retention=P7D")
                .run(context -> assertThat(context.getBean(LoginHistoryProperties.class).retentionDays())
                        .isEqualTo(7));
    }

    @Test
    void retentionShorterThanADayOrAnEmptyBatchFailBinding() {
        // retention_days is exposed in whole days, so anything under one day would read as 0.
        runner.withPropertyValues("users.login-history.retention=PT12H")
                .run(context -> assertThat(context.getStartupFailure()).isNotNull());
        runner.withPropertyValues("users.login-history.purge-batch-size=0")
                .run(context -> assertThat(context.getStartupFailure()).isNotNull());
    }

    @Test
    void aRetentionThatIsNotAWholeNumberOfDaysFailsBinding() {
        // P1DT12H would purge at 36 h while retention_days reported 1: the screen would
        // promise less history than is actually kept.
        runner.withPropertyValues("users.login-history.retention=P1DT12H")
                .run(context -> assertThat(context.getStartupFailure()).isNotNull());
        runner.withPropertyValues("users.login-history.retention=PT36H")
                .run(context -> assertThat(context.getStartupFailure()).isNotNull());
        runner.withPropertyValues("users.login-history.retention=PT48H")
                .run(context -> assertThat(context.getBean(LoginHistoryProperties.class).retentionDays())
                        .isEqualTo(2));
    }
}
