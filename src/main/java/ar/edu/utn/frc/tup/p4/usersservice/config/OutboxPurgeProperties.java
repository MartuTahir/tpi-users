package ar.edu.utn.frc.tup.p4.usersservice.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Purge of published outbox rows; every value has a default.
 * @param enabled whether the purge is scheduled
 * @param retention age before a published row is deleted; at least one hour
 * @param interval delay between purge runs
 * @param batchSize rows per statement, from 1 to {@value #MAX_BATCH_SIZE}
 * @param maxBatchesPerRun most statements one run executes, even if the last was full
 * @param lockTtl crash-recovery duration of the single-instance Redis lease;
 *     it must comfortably exceed the worst-case DELETE of batchSize rows
 */
@SuppressWarnings("PMD.CommentSize") // one @param per record component
@Validated
@ConfigurationProperties(prefix = "users.outbox.purge")
public record OutboxPurgeProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("P7D") @NotNull @DurationMin(hours = 1) Duration retention,
        @DefaultValue("PT1H") @NotNull @DurationMin(nanos = 1) Duration interval,
        @DefaultValue("500") @Positive @Max(OutboxPurgeProperties.MAX_BATCH_SIZE) int batchSize,
        @DefaultValue("100") @Positive int maxBatchesPerRun,
        @DefaultValue("PT5M") @NotNull @DurationMin(seconds = 1) Duration lockTtl) {

    /** Largest batch accepted: a bigger DELETE holds row locks for longer. */
    public static final int MAX_BATCH_SIZE = 5000;
}
