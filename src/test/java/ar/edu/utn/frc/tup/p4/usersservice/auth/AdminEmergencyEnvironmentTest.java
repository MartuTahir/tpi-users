package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.cli.AdminEmergencyEnvironment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AdminEmergencyEnvironmentTest {

    @Test
    void normalAndLegacyRecoveryModesKeepTheirConfiguration() {
        MockEnvironment environment = new MockEnvironment().withProperty("users.breakglass.run", "true")
                .withProperty("users.bootstrap.enabled", "true").withProperty("users.kafka.listener-auto-startup", "true");
        new AdminEmergencyEnvironment().postProcessEnvironment(environment, new SpringApplication());
        assertThat(environment.getPropertySources().contains("adminEmergencyIsolation")).isFalse();
        assertThat(environment.getProperty("users.breakglass.run")).isEqualTo("true");
        assertThat(environment.getProperty("users.bootstrap.enabled")).isEqualTo("true");
        assertThat(environment.getProperty("users.kafka.listener-auto-startup")).isEqualTo("true");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "servlet", "reactive"})
    void rejectsUnsafeWebConfigurationBeforeContextCreation(String webType) {
        MockEnvironment environment = new MockEnvironment().withProperty("users.admin-emergency-recovery.run", "true")
                .withProperty("spring.main.web-application-type", webType);
        assertThatThrownBy(() -> new AdminEmergencyEnvironment().postProcessEnvironment(environment, new SpringApplication()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("web-application-type=none");
    }
}
