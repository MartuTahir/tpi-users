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
@SuppressWarnings("PMD.CommentSize")
public record JwtProperties(
        String issuer,
        @DurationMin(seconds = 1) Duration accessTtl,
        @DurationMin(seconds = 1) Duration refreshTtl,
        @DurationMin(seconds = 1) Duration serviceTtl,
        @DurationMin(seconds = 1) Duration assessmentMaxTtl,
        String privateKeyPath,
        String publicKeysDir,
        String activeKid,
        @DefaultValue("PT30S") @DurationMin(seconds = 0) Duration refreshReuseGrace,
        @DefaultValue("PT10M") @DurationMin(seconds = 1) Duration agentTtl) {

    /** Minutes of the longest agent token lifetime the gateway accepts. */
    private static final int AGENT_TTL_CEILING_MINUTES = 15;

    /** Longest lifetime an agent token may be configured with; the gateway rejects anything longer. */
    public static final Duration AGENT_TTL_CEILING = Duration.ofMinutes(AGENT_TTL_CEILING_MINUTES);

    /**
     * Canonical constructor used by the binder.
     *
     * @param issuer value of the {@code iss} claim
     * @param accessTtl lifetime of a person access token
     * @param refreshTtl lifetime of a refresh token
     * @param serviceTtl lifetime of a service token
     * @param assessmentMaxTtl longest assessment token lifetime
     * @param privateKeyPath signing key location
     * @param publicKeysDir published key directory
     * @param activeKid id of the signing key
     * @param refreshReuseGrace refresh reuse grace
     * @param agentTtl lifetime of an agent token, at most {@link #AGENT_TTL_CEILING}
     */
    public JwtProperties {
        if (agentTtl != null && agentTtl.compareTo(AGENT_TTL_CEILING) > 0) {
            throw new IllegalArgumentException("users.jwt.agent-ttl must not exceed " + AGENT_TTL_CEILING);
        }
    }
}
