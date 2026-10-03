package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A non-positive invitation TTL must stop the application from starting. */
class RegistrationPropertiesTest {

    private static final String TTL_PROPERTY = "users.registration.invitation-ttl";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(EnableRegistrationProperties.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(RegistrationProperties.class)
    static class EnableRegistrationProperties { }

    @Test
    void theDefaultTtlIsSevenDays() {
        runner.run(context -> {
            assertThat(context.getStartupFailure()).isNull();
            assertThat(context.getBean(RegistrationProperties.class).invitationTtl())
                    .isEqualTo(Duration.ofDays(7));
        });
    }

    @Test
    void aCustomTtlBinds() {
        runner.withPropertyValues(TTL_PROPERTY + "=PT2H")
                .run(context -> {
                    assertThat(context.getStartupFailure()).isNull();
                    assertThat(context.getBean(RegistrationProperties.class).invitationTtl())
                            .isEqualTo(Duration.ofHours(2));
                });
    }

    @Test
    void aZeroTtlFailsStartup() {
        runner.withPropertyValues(TTL_PROPERTY + "=PT0S")
                .run(context -> assertThat(context.getStartupFailure())
                        .isNotNull()
                        .rootCause()
                        .hasMessageContaining(TTL_PROPERTY));
    }

    @Test
    void aNegativeTtlFailsStartup() {
        runner.withPropertyValues(TTL_PROPERTY + "=-PT1S")
                .run(context -> assertThat(context.getStartupFailure())
                        .isNotNull()
                        .rootCause()
                        .hasMessageContaining(TTL_PROPERTY));
    }

    @Test
    void aNullTtlFailsConstruction() {
        assertThatThrownBy(() -> new RegistrationProperties(List.of("frc.utn.edu.ar"), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(TTL_PROPERTY);
    }
}
