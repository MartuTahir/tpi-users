package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.bind.Name;

import java.time.Duration;
import java.util.List;

// A launch parameter, never a constant: the deployment decides which domains
// are institutional, and listing more than one is a config change, not code.
/**
 * SPEC §16.1 - self-registration is restricted to the institutional domain(s),
 * bound from {@code users.registration.allowed-domains}.
 *
 * @param allowedDomains the domains allowed to self-register
 * @param invitationTtl how long the invitation code lives in Redis; it must
 *                      outlast the activation link and the roster reconciler
 */
@ConfigurationProperties(prefix = "users.registration")
public record RegistrationProperties(
        @Name("allowed-domains") List<String> allowedDomains,
        @Name("invitation-ttl") @DefaultValue("P7D") Duration invitationTtl) {

    /** Fails the startup, naming the property, on a non-positive TTL. */
    public RegistrationProperties {
        if (invitationTtl == null || invitationTtl.isZero() || invitationTtl.isNegative()) {
            throw new IllegalArgumentException("users.registration.invitation-ttl must be a positive duration");
        }
    }
}
