package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * SPEC §16.1: self-registration limited to configured institutional domains.
 * Kept apart from RegistrationService so other roles can reuse
 * {@code validate(email)} without changing this class.
 * Domains come from {@code users.registration.allowed-domains}.
 */
@Component
public class InstitutionalEmailPolicy {

    /** Normalized institutional domains allowed for self-registration. */
    private final List<String> allowedDomains;

    /**
     * Loads the allowed domains from registration properties.
     *
     * @param properties registration configuration holding allowed domains
     */
    public InstitutionalEmailPolicy(RegistrationProperties properties) {
        this.allowedDomains = normalize(properties.allowedDomains());
    }

    /**
     * Rejects non-institutional emails with 403 {@code email-not-whitelisted}.
     *
     * @param email the address to validate
     */
    public void validate(String email) {
        if (!isAllowed(email)) {
            throw ApiException.emailNotWhitelisted(
                    "Registration accepts only institutional e-mails ("
                    + String.join(", ", allowedDomains) + ").", allowedDomains);
        }
    }

    /**
     * Whether the email's domain is in the configured allow-list.
     * Subclasses that override must keep the domain normalization rules.
     *
     * @param email the address to check
     * @return {@code true} when the domain is allowed
     */
    public boolean isAllowed(String email) {
        String domain = domainOf(email);
        return domain != null && allowedDomains.contains(domain);
    }

    /**
     * The lowercased part after the last {@code @}, or null when there is none.
     *
     * @param email the raw email address
     * @return the domain, or {@code null} when absent
     */
    private static String domainOf(String email) {
        if (email == null) {
            return null;
        }
        int at = email.lastIndexOf('@');
        if (at < 0 || at == email.length() - 1) {
            return null;
        }
        String domain = email.substring(at + 1).trim().toLowerCase(Locale.ROOT);
        return domain.isEmpty() ? null : domain;
    }

    /**
     * Normalizes configured domains for case- and prefix-insensitive matching.
     *
     * @param domains raw domains from configuration
     * @return normalized domain list
     */
    private static List<String> normalize(List<String> domains) {
        if (domains == null) {
            return List.of();
        }
        return domains.stream()
                .filter(d -> d != null && !d.isBlank())
                .map(d -> d.trim().toLowerCase(Locale.ROOT))
                .map(d -> d.startsWith("@") ? d.substring(1) : d)
                .toList();
    }
}
