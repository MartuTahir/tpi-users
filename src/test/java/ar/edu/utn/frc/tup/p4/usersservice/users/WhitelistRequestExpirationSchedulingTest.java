package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.config.WhitelistRequestProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.locks.WhitelistRequestExpirationLock;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistRequestExpirationJob;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistRequestExpirationService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** Conditional job registration and the actual Spring scheduling post-processor. */
class WhitelistRequestExpirationSchedulingTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(SchedulingConfiguration.class);

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @EnableConfigurationProperties(WhitelistRequestProperties.class)
    @Import(WhitelistRequestExpirationJob.class)
    static class SchedulingConfiguration {
        @Bean
        Clock clock() { return Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC); }

        @Bean
        WhitelistRequestExpirationLock lease() { return mock(WhitelistRequestExpirationLock.class); }

        @Bean
        WhitelistRequestExpirationService worker() { return mock(WhitelistRequestExpirationService.class); }
    }

    @Test
    void enabledJobRegistersAnAutomaticScheduledTask() {
        runner.withPropertyValues("users.whitelist.requests.expiration-job-enabled=true").run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(WhitelistRequestExpirationJob.class);
            assertThat(context.getBean(ScheduledAnnotationBeanPostProcessor.class).getScheduledTasks()).hasSize(1);
            // The mock lease denies ownership, so even an immediate first tick cannot run database work.
            verifyNoInteractions(context.getBean(WhitelistRequestExpirationService.class));
        });
    }

    @Test
    void disabledJobRegistersNeitherTheBeanNorAnAutomaticTask() {
        runner.withPropertyValues("users.whitelist.requests.expiration-job-enabled=false").run(context -> {
            assertThat(context).hasNotFailed().doesNotHaveBean(WhitelistRequestExpirationJob.class);
            assertThat(context.getBean(ScheduledAnnotationBeanPostProcessor.class).getScheduledTasks()).isEmpty();
            verifyNoInteractions(context.getBean(WhitelistRequestExpirationLock.class),
                    context.getBean(WhitelistRequestExpirationService.class));
        });
    }
}
