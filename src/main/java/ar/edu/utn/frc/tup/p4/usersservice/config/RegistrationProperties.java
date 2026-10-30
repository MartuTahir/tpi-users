package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Self-registration lifetime settings; organization email domains come from Backoffice.
 *
 * @param invitationTtl how long the invitation code lives in Redis; it must
 *                      outlast the activation link and the roster reconciler
 */
@ConfigurationProperties(prefix = "users.registration")
public record RegistrationProperties(
        @org.springframework.boot.context.properties.bind.Name("invitation-ttl")
        @DefaultValue("P7D") Duration invitationTtl) {

    /** Fails the startup, naming the property, on a non-positive TTL. */
    public RegistrationProperties {
        if (invitationTtl == null || invitationTtl.isZero() || invitationTtl.isNegative()) {
            throw new IllegalArgumentException("users.registration.invitation-ttl must be a positive duration");
        }
    }
}
