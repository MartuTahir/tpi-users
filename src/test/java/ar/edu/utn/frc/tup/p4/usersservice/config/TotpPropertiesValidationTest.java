package ar.edu.utn.frc.tup.p4.usersservice.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** A bad window or a blank issuer stops the application at start instead of failing every code later. */
class TotpPropertiesValidationTest {

    private static final String KEY = "dGVzdC10ZXN0LXRlc3QtdGVzdC10ZXN0LXRlc3QtMzI=";

    /** Binds the settings the way the application does. */
    @EnableConfigurationProperties(TotpProperties.class)
    static class Binding { }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Binding.class)
            .withPropertyValues("users.totp.encryption-key=" + KEY);

    @Test
    void acceptsTheDefaults() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(TotpProperties.class).windowSteps()).isEqualTo(1);
        });
    }

    @Test
    void acceptsBothEndsOfTheRange() {
        runner.withPropertyValues("users.totp.window-steps=0").run(context -> assertThat(context).hasNotFailed());
        runner.withPropertyValues("users.totp.window-steps=2").run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void rejectsANegativeWindowBecauseItWouldRefuseEveryCode() {
        runner.withPropertyValues("users.totp.window-steps=-1").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("window-steps");
        });
    }

    @Test
    void rejectsAWindowThatWouldMakeReplayAndGuessingEasier() {
        runner.withPropertyValues("users.totp.window-steps=3").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("window-steps");
        });
    }

    @Test
    void rejectsABlankIssuer() {
        runner.withPropertyValues("users.totp.issuer= ").run(context -> assertThat(context).hasFailed());
    }
}
