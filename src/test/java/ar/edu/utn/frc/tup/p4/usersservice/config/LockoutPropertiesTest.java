package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** A lockout duration that is not positive must stop the application from starting. */
class LockoutPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(EnableLockoutProperties.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(LockoutProperties.class)
    static class EnableLockoutProperties { }

    @Test
    void positiveDurationsBind() {
        runner.withPropertyValues(
                        "users.ratelimit.lockout.base=PT30S",
                        "users.ratelimit.lockout.max=PT15M",
                        "users.ratelimit.lockout.strike-ttl=PT24H")
                .run(context -> {
                    assertThat(context.getStartupFailure()).isNull();
                    assertThat(context.getBean(LockoutProperties.class).strikeTtl())
                            .isEqualTo(Duration.ofHours(24));
                });
    }

    @ParameterizedTest
    @CsvSource({
            "base,base,PT0S",
            "max,max,PT0S",
            "strike-ttl,strikeTtl,PT0S",
            "base,base,-PT1S"
    })
    void aNonPositiveDurationFailsStartup(String property, String field, String value) {
        runner.withPropertyValues("users.ratelimit.lockout." + property + "=" + value)
                .run(context -> assertThat(context.getStartupFailure())
                        .isNotNull()
                        .rootCause()
                        .hasMessageContaining(field));
    }

    @Test
    void aBaseLongerThanMaxFailsStartup() {
        // Otherwise the first lock would be silently capped to `max`.
        runner.withPropertyValues(
                        "users.ratelimit.lockout.base=PT1H",
                        "users.ratelimit.lockout.max=PT30S",
                        "users.ratelimit.lockout.strike-ttl=PT24H")
                .run(context -> assertThat(context.getStartupFailure())
                        .isNotNull()
                        .rootCause()
                        .hasMessageContaining("baseWithinMax"));
    }
}
