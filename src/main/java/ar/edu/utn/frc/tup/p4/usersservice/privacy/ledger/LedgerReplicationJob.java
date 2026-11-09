package ar.edu.utn.frc.tup.p4.usersservice.privacy.ledger;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Copies new erasure-ledger entries to the ledger bucket. */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix = "users.privacy.ledger",
        name = "replicate", havingValue = "true", matchIfMissing = true)
public class LedgerReplicationJob {

    /** The replicator. */
    private final LedgerReplicator replicator;

    /** @param ledgerReplicator the replicator */
    public LedgerReplicationJob(LedgerReplicator ledgerReplicator) {
        this.replicator = ledgerReplicator;
    }

    /** Runs the replication. */
    @Scheduled(initialDelayString = "${users.privacy.ledger.initial-delay:PT1M}",
            fixedDelayString = "${users.privacy.ledger.delay:PT1M}")
    public void run() {
        replicator.replicate();
    }
}
