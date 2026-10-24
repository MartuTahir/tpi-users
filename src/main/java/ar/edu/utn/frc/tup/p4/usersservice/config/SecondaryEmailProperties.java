package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

import java.util.List;
import java.util.Locale;

/**
 * The institution's own domains, which cannot be a backup or Google address.
 * Not the self-registration list, which may include Gmail. Normalized here and
 * never empty.
 *
 * @param institutionalDomains the normalized domains rejected as backup, each
 *                             also rejecting its subdomains
 */
@ConfigurationProperties(prefix = "users.secondary-email")
public record SecondaryEmailProperties(@Name("institutional-domains") List<String> institutionalDomains) {

    /** Normalizes the list; fails the startup when nothing is left. */
    public SecondaryEmailProperties {
        institutionalDomains = institutionalDomains == null ? List.of()
                : institutionalDomains.stream()
                        .filter(domain -> domain != null)
                        .map(SecondaryEmailProperties::normalize)
                        .filter(domain -> !domain.isEmpty())
                        .distinct()
                        .toList();
        if (institutionalDomains.isEmpty()) {
            throw new IllegalArgumentException("users.secondary-email.institutional-domains must list a domain");
        }
    }

    private static String normalize(String raw) {
        String domain = raw.trim().toLowerCase(Locale.ROOT);
        if (domain.startsWith("@")) {
            domain = domain.substring(1);
        }
        if (domain.startsWith("*.")) {
            domain = domain.substring(2);
        }
        while (domain.startsWith(".")) {
            domain = domain.substring(1);
        }
        while (domain.endsWith(".")) {
            domain = domain.substring(0, domain.length() - 1);
        }
        return domain;
    }
}
