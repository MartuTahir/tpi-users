package ar.edu.utn.frc.tup.p4.usersservice.shared.tx;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * DEC-47: restores single-use credentials in Redis when the MySQL transaction
 * rolls back. See method {@link #run(Runnable)} for the full rationale.
 */
@SuppressWarnings("PMD.CommentSize")   // DEC-47 rationale exceeds PMD's line cap
public final class OnRollback {

    /** Logger for restore-on-rollback outcomes. */
    private static final Logger LOG = LoggerFactory.getLogger(OnRollback.class);

    private OnRollback() { }

    /**
     * DEC-47: runs {@code action} only if the current MySQL transaction rolls
     * back (afterCompletion with STATUS_ROLLED_BACK).
     *
     * <p>Redis does not participate in @Transactional: a consume performed
     * inside the method is NOT undone when MySQL rolls back. Flows that burn a
     * single-use credential (activation link, reset token) restore the consumed
     * keys from here, so a failed commit never leaves the user with a dead link.
     *
     * <p>If no transaction is active this is a no-op: there is nothing that can
     * roll back. A caller reaching this branch outside a transaction is a
     * programming error, but it must not throw.
     *
     * <p>Failures inside the callback are logged and swallowed: the rollback
     * already happened, a Redis error here must not mask the original failure.
     * If the restore itself fails the key stays burned — identical to today's
     * behavior, no regression.
     *
     * @param action the restore logic to run when the transaction rolls back
     */
    public static void run(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        if (status == STATUS_ROLLED_BACK) {
                            try {
                                action.run();
                            } catch (RuntimeException e) {
                                LOG.error("REDIS_RESTORE_ON_ROLLBACK_FAILED", e);
                            }
                        }
                    }
                });
    }
}
