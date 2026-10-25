package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The backup-address domains: Spring binding, normalization, and the startup failure. */
class SecondaryEmailPropertiesTest {

    private static final String PROPERTY = "users.secondary-email.institutional-domains";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(EnableSecondaryEmailProperties.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(SecondaryEmailProperties.class)
    static class EnableSecondaryEmailProperties { }

    @Test
    void aCommaSeparatedValueBindsToTheList() {
        runner.withPropertyValues(PROPERTY + "=frc.utn.edu.ar, Other.edu.ar")
                .run(context -> assertThat(context.getBean(SecondaryEmailProperties.class).institutionalDomains())
                        .containsExactly("frc.utn.edu.ar", "other.edu.ar"));
    }

    @Test
    void withoutTheValueTheApplicationDoesNotStart() {
        runner.run(context -> assertThat(context.getStartupFailure()).isNotNull());
    }

    @Test
    void aBareAtSignOrDotsLeaveNoDomainAndFailTheStartup() {
        runner.withPropertyValues(PROPERTY + "=@, ., *.")
                .run(context -> assertThat(context.getStartupFailure()).isNotNull());
    }

    @Test
    void theDomainsAreNormalizedBeforeTheyAreKept() {
        SecondaryEmailProperties properties = new SecondaryEmailProperties(
                Arrays.asList(null, " @FRC.utn.edu.ar ", "*.frc.utn.edu.ar", ".a.edu.ar.", ""));
        assertThat(properties.institutionalDomains()).containsExactly("frc.utn.edu.ar", "a.edu.ar");
    }

    @Test
    void aNullOrBlankListIsRejected() {
        assertThatThrownBy(() -> new SecondaryEmailProperties(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SecondaryEmailProperties(List.of("  ")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
