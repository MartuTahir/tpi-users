package ar.edu.utn.frc.tup.p4.usersservice.privacy.execution;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Resends the erasure order of executions that wait for a silent service
 * (same execution id, three times, every 6 hours by default) and then marks
 * the silent services TIMED_OUT.
 */
@Component
@ConditionalOnProperty(prefix = "users.privacy.execution-timeouts", name = "enabled",
        havingValue = "true", matchIfMissing = true)
public class PrivacyExecutionTimeoutJob {

    /** The orchestrator. */
    private final PrivacyExecutionService execution;

    /** Time between sends. */
    private final Duration interval;

    /**
     * @param executions orchestrator
     * @param resendEvery time between sends
     */
    public PrivacyExecutionTimeoutJob(PrivacyExecutionService executions,
                                      @Value("${users.privacy.execution-timeouts.interval:PT6H}")
                                      Duration resendEvery) {
        this.execution = executions;
        this.interval = resendEvery;
    }

    /** Runs the sweep. */
    @Scheduled(initialDelayString = "${users.privacy.execution-timeouts.initial-delay:PT5M}",
            fixedDelayString = "${users.privacy.execution-timeouts.delay:PT15M}")
    public void run() {
        execution.sweepTimeouts(interval);
    }
}
