package ar.edu.utn.frc.tup.p4.usersservice.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * DEC-56: settings of the trusted devices that skip the second factor.
 *
 * @param ttl sliding lifetime of a trusted device; every successful use renews it
 * @param defaultMaxDevices cold-start limit per user until Backoffice answers
 * @param hardMaxDevices ceiling Redis enforces whatever the parameter says
 * @param reuseMarkerTtl how long a rotated token is remembered to recognise its reuse
 * @param reuseGrace window in which a rotated token is a lost race, not a theft
 * @param backofficeKey Backoffice parameter key holding the limit; blank disables the read
 */
@SuppressWarnings("PMD.CommentSize")
@Validated
@ConfigurationProperties(prefix = "users.trusted-device")
public record TrustedDeviceProperties(
        @DefaultValue("P10D") @NotNull @DurationMin(days = 1) Duration ttl,
        @DefaultValue("5") @Min(0) @Max(TrustedDeviceProperties.CEILING) int defaultMaxDevices,
        @DefaultValue("10") @Min(1) @Max(TrustedDeviceProperties.CEILING) int hardMaxDevices,
        @DefaultValue("PT48H") @NotNull @DurationMin(hours = 1) Duration reuseMarkerTtl,
        @DefaultValue("PT10S") @NotNull Duration reuseGrace,
        @DefaultValue("") String backofficeKey) {

    /** Largest limit anything may carry; Backoffice, the provider and Redis all stop here. */
    public static final int CEILING = 10;
}
