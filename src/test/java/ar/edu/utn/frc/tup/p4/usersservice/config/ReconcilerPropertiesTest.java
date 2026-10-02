package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

/** A non-positive reconciler limit must stop the application from starting. */
class ReconcilerPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(EnableReconcilerProperties.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(ReconcilerProperties.class)
    static class EnableReconcilerProperties { }

    @Test
    void positiveLimitsBind() {
        runner.withPropertyValues(
                        "users.courses.reconcile-max-attempts=12",
                        "users.courses.reconcile-batch-size=50")
                .run(context -> {
                    assertThat(context.getStartupFailure()).isNull();
                    ReconcilerProperties props = context.getBean(ReconcilerProperties.class);
                    assertThat(props.maxAttempts()).isEqualTo(12);
                    assertThat(props.batchSize()).isEqualTo(50);
                });
    }

    @Test
    void theDefaultsApplyWhenUnset() {
        runner.run(context -> {
            assertThat(context.getStartupFailure()).isNull();
            ReconcilerProperties props = context.getBean(ReconcilerProperties.class);
            assertThat(props.maxAttempts()).isEqualTo(12);
            assertThat(props.batchSize()).isEqualTo(50);
        });
    }

    @ParameterizedTest
    @CsvSource({
            "reconcile-max-attempts,0",
            "reconcile-max-attempts,-3",
            "reconcile-batch-size,0",
            "reconcile-batch-size,-1"
    })
    void aNonPositiveLimitFailsStartup(String property, String value) {
        runner.withPropertyValues("users.courses." + property + "=" + value)
                .run(context -> assertThat(context.getStartupFailure())
                        .isNotNull()
                        .rootCause()
                        .isInstanceOf(IllegalArgumentException.class)
                        .hasMessageContaining(property));
    }
}
