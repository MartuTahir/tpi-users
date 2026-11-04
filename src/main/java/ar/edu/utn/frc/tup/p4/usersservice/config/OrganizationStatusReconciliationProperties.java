package ar.edu.utn.frc.tup.p4.usersservice.config;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Periodic repair of the Redis copy of organization status; every value has a default.
 * @param enabled whether the reconciler is scheduled
 * @param interval delay between the end of one sweep and the start of the next
 * @param batchSize organizations read from the database per page
 * @param lockTtl crash-recovery duration of the single-instance Redis lease;
 *     it must exceed the worst-case duration of one sweep
 */
@SuppressWarnings("PMD.CommentSize") // one @param per record component
@Validated
@ConfigurationProperties(prefix = "users.organizations.status-reconciliation")
public record OrganizationStatusReconciliationProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("PT30S") @NotNull @DurationMin(seconds = 1) Duration interval,
        @DefaultValue("200") @Positive int batchSize,
        @DefaultValue("PT2M") @NotNull @DurationMin(seconds = 1) Duration lockTtl) {
}
