package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

import java.util.List;

// A launch parameter, never a constant: the deployment decides which domains
// are institutional, and listing more than one is a config change, not code.
/**
 * SPEC §16.1 - self-registration is restricted to the institutional domain(s),
 * bound from {@code users.registration.allowed-domains}.
 *
 * @param allowedDomains the domains allowed to self-register
 */
@ConfigurationProperties(prefix = "users.registration")
public record RegistrationProperties(@Name("allowed-domains") List<String> allowedDomains) { }
