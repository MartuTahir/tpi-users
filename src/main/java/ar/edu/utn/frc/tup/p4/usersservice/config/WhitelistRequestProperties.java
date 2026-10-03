package ar.edu.utn.frc.tup.p4.usersservice.config;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Configurable whitelist request expiration policy.
 * @param expirationTtl lifetime of newly created requests
 * @param expirationPollingDelay delay between expiration cycles
 * @param expirationLockTtl crash-recovery lease duration
 * @param expirationBatchSize maximum rows attempted per cycle
 * @param expirationJobEnabled whether scheduling is enabled
 */
@Validated
@ConfigurationProperties(prefix = "users.whitelist.requests")
public record WhitelistRequestProperties(
        @DefaultValue("P7D") @NotNull @DurationMin(nanos = 1) Duration expirationTtl,
        @DefaultValue("PT5M") @NotNull @DurationMin(nanos = 1) Duration expirationPollingDelay,
        @DefaultValue("PT4M") @NotNull @DurationMin(millis = 1) Duration expirationLockTtl,
        @DefaultValue("100") @Positive int expirationBatchSize,
        @DefaultValue("true") boolean expirationJobEnabled) {
}
