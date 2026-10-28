package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** A token lifetime that is not positive must stop the application from starting. */
class JwtPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(EnableJwtProperties.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(JwtProperties.class)
    static class EnableJwtProperties { }

    @Test
    void positiveLifetimesBind() {
        runner.withPropertyValues(
                        "users.jwt.access-ttl=PT15M",
                        "users.jwt.refresh-ttl=P7D",
                        "users.jwt.service-ttl=PT5M")
                .run(context -> {
                    assertThat(context.getStartupFailure()).isNull();
                    assertThat(context.getBean(JwtProperties.class).refreshTtl())
                            .isEqualTo(Duration.ofDays(7));
                    assertThat(context.getBean(JwtProperties.class).refreshReuseGrace())
                            .isEqualTo(Duration.ofSeconds(30));
                });
    }

    @Test
    void aZeroReuseGraceBindsAndTurnsTheGraceOff() {
        runner.withPropertyValues("users.jwt.refresh-reuse-grace=PT0S")
                .run(context -> {
                    assertThat(context.getStartupFailure()).isNull();
                    assertThat(context.getBean(JwtProperties.class).refreshReuseGrace()).isZero();
                });
    }

    @ParameterizedTest
    @CsvSource({
            "access-ttl,accessTtl,PT0S",
            "refresh-ttl,refreshTtl,PT0S",
            "service-ttl,serviceTtl,PT0S",
            "refresh-ttl,refreshTtl,-PT1S",
            "refresh-reuse-grace,refreshReuseGrace,-PT1S"
    })
    void aNonPositiveLifetimeFailsStartup(String property, String field, String value) {
        runner.withPropertyValues("users.jwt." + property + "=" + value)
                .run(context -> assertThat(context.getStartupFailure())
                        .isNotNull()
                        .rootCause()
                        .hasMessageContaining(field));
    }
}
