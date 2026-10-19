package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The purge on a full application context with the job enabled, which the
 * test profile turns off for every other IT. A retention of a century keeps
 * the startup run from deleting rows other ITs seed on purpose; an interval
 * no other job uses identifies the purge task among the scheduled ones.
 */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = {
        "users.outbox.purge.enabled=true",
        "users.outbox.purge.retention=P36500D",
        "users.outbox.purge.interval=PT47M"})
class OutboxPurgeStartupIT extends AbstractIntegrationTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private List<ScheduledTaskHolder> scheduledTasks;

    @Test
    void theJobIsABeanAndIsScheduledWithTheBoundInterval() {
        assertThat(context.getBeansOfType(OutboxPurgeJob.class)).hasSize(1);

        List<Duration> fixedDelays = scheduledTasks.stream()
                .flatMap(holder -> holder.getScheduledTasks().stream())
                .map(scheduled -> scheduled.getTask())
                .filter(FixedDelayTask.class::isInstance)
                .map(task -> ((FixedDelayTask) task).getIntervalDuration())
                .toList();

        assertThat(fixedDelays).contains(Duration.ofMinutes(47));
    }

    @Test
    void aRunOnTheFullContextEndsWithoutAnyFailureLog(CapturedOutput output) {
        context.getBean(OutboxPurgeJob.class).purge();

        assertThat(output.getAll()).doesNotContain(
                "OUTBOX_PURGE_FAILED",
                "OUTBOX_PURGE_LOCK_LOST",
                "OUTBOX_PURGE_BATCH_SLOW",
                "OUTBOX_PURGE_LOCK_RELEASE_FAILED");
    }
}
