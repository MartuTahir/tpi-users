package ar.edu.utn.frc.tup.p4.usersservice.privacy.automation;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Runs the retention sweep every day (users.privacy.sweep.enabled). */
@Component
@ConditionalOnProperty(prefix = "users.privacy.sweep", name = "enabled", havingValue = "true",
        matchIfMissing = true)
public class RetentionSweepJob {

    /** The sweep. */
    private final RetentionSweepService sweeps;

    /** @param sweepService the sweep */
    public RetentionSweepJob(RetentionSweepService sweepService) {
        this.sweeps = sweepService;
    }

    /** Runs the sweep for real, as the system. */
    @Scheduled(initialDelayString = "${users.privacy.sweep.initial-delay:PT1H}",
            fixedDelayString = "${users.privacy.sweep.delay:P1D}")
    public void run() {
        sweeps.run(false, null);
    }
}
