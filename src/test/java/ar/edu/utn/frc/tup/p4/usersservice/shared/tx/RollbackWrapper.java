package ar.edu.utn.frc.tup.p4.usersservice.shared.tx;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Runs an action inside its own REQUIRES_NEW transaction and then aborts it.
 *
 * <p>Flows annotated with the default REQUIRED propagation join this
 * transaction, so whatever they did inside is undone by the rollback — the
 * exact failure mode the rollback-compensation ITs exist to pin. With the
 * pre-fix code the single-use key stays burned after the rollback; with
 * DEC-47's OnRollback the consumed keys come back and the retry succeeds.
 *
 * <p>Registered through the project's Config pattern (see
 * TestActivationSpy/TestResetSpy): top-level @TestComponent beans are not
 * auto-detected here, each IT declares the Config it needs.
 */
@TestConfiguration
public class RollbackWrapper {

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void runAndRollback(Runnable action) {
        action.run();
        throw new RuntimeException("force rollback");
    }

    @TestConfiguration
    public static class Config {
        @Bean
        RollbackWrapper rollbackWrapper() {
            return new RollbackWrapper();
        }
    }
}