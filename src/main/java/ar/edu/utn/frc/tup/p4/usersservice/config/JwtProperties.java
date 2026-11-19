package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

// The lifetimes must be positive: Redis rejects a zero or negative expiry, so a
// bad value would only surface later as a failing login. Validating here stops
// the application from starting instead. The refresh reuse grace may be zero,
// which turns the grace off.
@Validated
@ConfigurationProperties(prefix = "users.jwt")
public record JwtProperties(
        String issuer,
        @DurationMin(seconds = 1) Duration accessTtl,
        @DurationMin(seconds = 1) Duration refreshTtl,
        @DurationMin(seconds = 1) Duration serviceTtl,
        @DurationMin(seconds = 1) Duration assessmentMaxTtl,
        String privateKeyPath,
        String publicKeysDir,
        String activeKid,
        @DefaultValue("PT30S") @DurationMin(seconds = 0) Duration refreshReuseGrace) {
}
