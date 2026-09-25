package ar.edu.utn.frc.tup.p4.usersservice.config;

import jakarta.validation.constraints.AssertTrue;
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
 * @param strikeTtl how long strikes last after the LAST offense (sliding)
 */
@Validated
@ConfigurationProperties(prefix = "users.ratelimit.lockout")
public record LockoutProperties(
        @DurationMin(seconds = 1) Duration base,
        @DurationMin(seconds = 1) Duration max,
        @DurationMin(seconds = 1) @Name("strike-ttl") Duration strikeTtl) {

    /**
     * A base longer than max would be silently capped on the first lock.
     *
     * @return whether base does not exceed max; nulls are left to binding
     */
    @AssertTrue(message = "base must not exceed max")
    public boolean isBaseWithinMax() {
        return base == null || max == null || base.compareTo(max) <= 0;
    }
}
