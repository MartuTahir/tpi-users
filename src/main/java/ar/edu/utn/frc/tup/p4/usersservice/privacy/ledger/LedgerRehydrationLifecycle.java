package ar.edu.utn.frc.tup.p4.usersservice.privacy.ledger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Runs the {@link LedgerRehydrator} before the web server starts, so that no
 * request is served between a restore and the moment the erased people are
 * erased again. If the ledger cannot be read the service does not start.
 * Switch on with {@code users.privacy.ledger.rehydrate-on-start}.
 */
@Component
@ConditionalOnProperty(prefix = "users.privacy.ledger", name = "rehydrate-on-start", havingValue = "true")
public final class LedgerRehydrationLifecycle implements SmartLifecycle {

    /** Starts before the web server (which uses MAX_VALUE - 1). */
    private static final int PHASE = Integer.MAX_VALUE - 100;

    /** Logs counts only. */
    private static final Logger LOG = LoggerFactory.getLogger(LedgerRehydrationLifecycle.class);

    /** The rehydrator. */
    private final LedgerRehydrator rehydrator;

    /** Whether it already ran. */
    private boolean running;

    /** @param ledgerRehydrator the rehydrator */
    public LedgerRehydrationLifecycle(LedgerRehydrator ledgerRehydrator) {
        this.rehydrator = ledgerRehydrator;
    }

    @Override
    public void start() {
        int again = rehydrator.rehydrate();
        LOG.info("LEDGER_REHYDRATED reapplied={}", again);
        running = true;
    }

    @Override
    public void stop() {
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return PHASE;
    }
}
