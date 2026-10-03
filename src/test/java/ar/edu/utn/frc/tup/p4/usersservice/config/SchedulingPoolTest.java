package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

/** The reconciler and the outbox poller share one scheduler; it needs room for both. */
class SchedulingPoolTest {

    private static final String POOL_SIZE_PROPERTY = "spring.task.scheduling.pool.size";

    // Loads the PRODUCTION application.properties instead of re-stating the
    // value, so this test fails when the pool-size line is removed from it.
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
            .withUserConfiguration(EnableSchedulingConfig.class)
            .withInitializer(context -> {
                try {
                    context.getEnvironment().getPropertySources()
                            .addLast(new ResourcePropertySource("classpath:application.properties"));
                } catch (IOException e) {
                    throw new IllegalStateException("application.properties is not on the test classpath", e);
                }
            });

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    static class EnableSchedulingConfig { }

    @Test
    void theSchedulerPoolIsSizedFromTheProperty() {
        runner.run(context -> {
            String configured = context.getEnvironment().getProperty(POOL_SIZE_PROPERTY);
            assertThat(configured)
                    .as("application.properties must declare spring.task.scheduling.pool.size")
                    .isNotNull();
            assertThat(context).hasSingleBean(ThreadPoolTaskScheduler.class);
            assertThat(context.getBean(ThreadPoolTaskScheduler.class)
                    .getScheduledThreadPoolExecutor().getCorePoolSize())
                    .isEqualTo(Integer.parseInt(configured));
        });
    }
}
