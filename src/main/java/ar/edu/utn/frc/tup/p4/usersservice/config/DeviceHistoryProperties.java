package ar.edu.utn.frc.tup.p4.usersservice.config;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Settings of the device history used by the attendance suspicion alerts.
 *
 * @param retention how long a browser-to-user pair is kept after the last login that used it
 * @param cookieTtl lifetime of the {@code fu_did} cookie in the browser
 * @param maxIdsPerLookup most user ids a lookup returns for one device
 */
@SuppressWarnings("PMD.CommentSize")
@Validated
@ConfigurationProperties(prefix = "users.device-history")
public record DeviceHistoryProperties(
        @DefaultValue("P365D") @NotNull @DurationMin(days = 1) Duration retention,
        @DefaultValue("P365D") @NotNull @DurationMin(days = 1) Duration cookieTtl,
        @DefaultValue("50") @Positive int maxIdsPerLookup) {
}
