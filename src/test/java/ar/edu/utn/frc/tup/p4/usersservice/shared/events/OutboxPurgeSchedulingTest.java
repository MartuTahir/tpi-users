package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.config.OutboxPurgeProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.locks.OutboxPurgeLock;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTask;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** Conditional registration of the outbox purge job and its scheduled task (#9813). */
class OutboxPurgeSchedulingTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(SchedulingConfiguration.class);

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @EnableConfigurationProperties(OutboxPurgeProperties.class)
    @Import(OutboxPurgeJob.class)
    static class SchedulingConfiguration {
        @Bean
        Clock clock() { return Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC); }

        @Bean
        OutboxPurgeLock lease() { return mock(OutboxPurgeLock.class); }

        @Bean
        OutboxRepository outbox() { return mock(OutboxRepository.class); }

        @Bean
        MeterRegistry registry() { return new SimpleMeterRegistry(); }
    }

    @Test
    void byDefaultTheJobRegistersOneTaskEveryHour() {
        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(OutboxPurgeJob.class);
            assertThat(delays(context)).containsExactly(Duration.ofHours(1));
            // The mock lease denies ownership, so even an immediate first tick cannot delete anything.
            verifyNoInteractions(context.getBean(OutboxRepository.class));
        });
    }

    @Test
    void theTaskRunsAtTheBoundInterval() {
        runner.withPropertyValues("users.outbox.purge.interval=PT2H").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(delays(context)).containsExactly(Duration.ofHours(2));
        });
    }

    private static List<Duration> delays(AssertableApplicationContext context) {
        Set<ScheduledTask> tasks = context.getBean(ScheduledAnnotationBeanPostProcessor.class).getScheduledTasks();
        return tasks.stream()
                .map(ScheduledTask::getTask)
                // A ClassCastException here means the task is no longer a fixed delay.
                .map(task -> ((FixedDelayTask) task).getIntervalDuration())
                .toList();
    }

    @Test
    void disabledJobRegistersNeitherTheBeanNorAnAutomaticTask() {
        runner.withPropertyValues("users.outbox.purge.enabled=false").run(context -> {
            assertThat(context).hasNotFailed().doesNotHaveBean(OutboxPurgeJob.class);
            assertThat(context.getBean(ScheduledAnnotationBeanPostProcessor.class).getScheduledTasks()).isEmpty();
            verifyNoInteractions(context.getBean(OutboxPurgeLock.class), context.getBean(OutboxRepository.class));
        });
    }
}
