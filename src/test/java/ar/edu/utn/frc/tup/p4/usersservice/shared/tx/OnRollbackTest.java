package ar.edu.utn.frc.tup.p4.usersservice.shared.tx;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OnRollbackTest {

    @Test
    void runsTheActionWhenTheTransactionRollsBack() {
        AtomicBoolean ran = new AtomicBoolean();
        TransactionSynchronizationManager.initSynchronization();
        try {
            OnRollback.run(() -> ran.set(true));
            triggerAfterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            assertThat(ran).isTrue();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void doesNotRunTheActionWhenTheTransactionCommits() {
        AtomicBoolean ran = new AtomicBoolean();
        TransactionSynchronizationManager.initSynchronization();
        try {
            OnRollback.run(() -> ran.set(true));
            triggerAfterCompletion(TransactionSynchronization.STATUS_COMMITTED);
            assertThat(ran).isFalse();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void doesNotRegisterAnythingWithoutAnActiveTransaction() {
        AtomicBoolean ran = new AtomicBoolean();

        OnRollback.run(() -> ran.set(true));

        assertThat(ran).isFalse();
    }

    @Test
    void swallowsFailuresInsideTheCallback() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            OnRollback.run(() -> {
                throw new IllegalStateException("restore failed");
            });

            // A failing restore must not mask the original rollback: the helper
            // logs and swallows, nothing propagates from the synchronization.
            triggerAfterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private static void triggerAfterCompletion(int status) {
        for (TransactionSynchronization sync
                : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCompletion(status);
        }
    }
}