package ar.edu.utn.frc.tup.p4.usersservice.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * #131 - login-history retention and purge; #4076 adds the alert switch.
 * @param retention age after which a login is deleted; at least one day
 * @param purgeInterval delay between purge runs
 * @param purgeBatchSize rows deleted per statement
 * @param purgeEnabled whether the purge is scheduled
 * @param alertsEnabled whether a new-device/new-place alert is sent
 */
@Validated
@ConfigurationProperties(prefix = "users.login-history")
public record LoginHistoryProperties(
        @DefaultValue("P30D") @NotNull @DurationMin(days = 1) Duration retention,
        @DefaultValue("PT24H") @NotNull @DurationMin(nanos = 1) Duration purgeInterval,
        @DefaultValue("1000") @Positive int purgeBatchSize,
        @DefaultValue("true") boolean purgeEnabled,
        @DefaultValue("false") boolean alertsEnabled) {

    /**
     * The retention in whole days, as the access history response exposes it.
     *
     * @return the retention in days
     */
    public long retentionDays() {
        return retention.toDays();
    }

    /**
     * Rejects P1DT12H: retention_days would understate it.
     *
     * @return whether the retention is a whole number of days
     */
    @AssertTrue(message = "must be a whole number of days")
    public boolean isRetentionInWholeDays() {
        return retention == null || retention.equals(Duration.ofDays(retention.toDays()));
    }
}
