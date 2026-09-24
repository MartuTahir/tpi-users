package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

// Same reason as JwtProperties: Redis rejects a zero or negative PX/EXPIRE, so a
// bad value would only surface at the first lockout. Fail startup instead.
/**
 * Progressive lockout durations shared by every rate-limit budget.
 *
 * @param base shortest lockout, doubled on each repeat offense
 * @param max longest lockout, the cap the doubling saturates at
 * @param strikeTtl how long a strike is remembered before it expires
 */
@Validated
@ConfigurationProperties(prefix = "users.ratelimit.lockout")
public record LockoutProperties(
        @DurationMin(seconds = 1) Duration base,
        @DurationMin(seconds = 1) Duration max,
        @DurationMin(seconds = 1) @Name("strike-ttl") Duration strikeTtl) {
}
