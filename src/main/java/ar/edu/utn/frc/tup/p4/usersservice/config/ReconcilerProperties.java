package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.bind.Name;

/**
 * Settings of the PENDING_COURSE reconciler, bound from {@code users.courses}.
 * Both limits must be positive: a zero batch would check nobody and a
 * non-positive maximum would never give up, each silently disabling the job.
 *
 * @param maxAttempts re-checks per user before the job gives up on them
 * @param batchSize max users re-checked per tick
 */
@ConfigurationProperties(prefix = "users.courses")
public record ReconcilerProperties(
        @Name("reconcile-max-attempts") @DefaultValue("12") int maxAttempts,
        @Name("reconcile-batch-size") @DefaultValue("50") int batchSize) {

    /** Fails the startup, naming the property, on a non-positive value. */
    public ReconcilerProperties {
        if (maxAttempts <= 0) {
            throw new IllegalArgumentException("users.courses.reconcile-max-attempts must be positive");
        }
        if (batchSize <= 0) {
            throw new IllegalArgumentException("users.courses.reconcile-batch-size must be positive");
        }
    }
}
