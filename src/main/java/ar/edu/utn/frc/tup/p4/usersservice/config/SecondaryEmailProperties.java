package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

import java.util.List;

/**
 * The domains that cannot be a backup address (and so cannot be linked through
 * Google): the institution's own. It is not the self-registration list, which
 * may include public providers such as Gmail that people do use as a backup.
 *
 * @param institutionalDomains the domains rejected as backup, each also
 *                             rejecting its subdomains
 */
@ConfigurationProperties(prefix = "users.secondary-email")
public record SecondaryEmailProperties(@Name("institutional-domains") List<String> institutionalDomains) {

    /** Fails the startup, naming the property, when no domain is configured. */
    public SecondaryEmailProperties {
        if (institutionalDomains == null || institutionalDomains.stream().noneMatch(d -> d != null && !d.isBlank())) {
            throw new IllegalArgumentException("users.secondary-email.institutional-domains must list a domain");
        }
    }
}
