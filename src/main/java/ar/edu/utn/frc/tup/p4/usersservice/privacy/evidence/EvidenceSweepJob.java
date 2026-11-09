package ar.edu.utn.frc.tup.p4.usersservice.privacy.evidence;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Deletes the evidence files nobody claimed within a day. */
@Component
public class EvidenceSweepJob {

    /** Evidence files. */
    private final EvidenceService evidence;

    /** @param evidenceService evidence files */
    public EvidenceSweepJob(EvidenceService evidenceService) {
        this.evidence = evidenceService;
    }

    /** Runs the sweep. */
    @Scheduled(initialDelayString = "${users.privacy.evidence.sweep-initial-delay:PT25M}",
            fixedDelayString = "${users.privacy.evidence.sweep-delay:PT1H}")
    public void run() {
        evidence.sweepPending();
    }
}
