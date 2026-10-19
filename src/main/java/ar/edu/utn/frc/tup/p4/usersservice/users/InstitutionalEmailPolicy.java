package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * SPEC §16.1: self-registration limited to configured institutional domains.
 * Kept apart from RegistrationService so other roles can reuse
 * {@code validate(email)} without changing this class. Domains come from
 * {@link InstitutionalDomainsProvider}, so a Backoffice change applies without
 * a redeploy.
 */
@Component
public class InstitutionalEmailPolicy {

    /** The current institutional domains, from the provider. */
    private final InstitutionalDomainsProvider domains;

    /**
     * @param domainsProvider provider holding the current institutional domains
     */
    public InstitutionalEmailPolicy(InstitutionalDomainsProvider domainsProvider) {
        this.domains = domainsProvider;
    }

    /**
     * Rejects non-institutional emails with 403 {@code email-not-whitelisted}.
     *
     * @param email the address to validate
     */
    public void validate(String email) {
        if (!isAllowed(email)) {
            // Read once: detail and params must show the same list.
            List<String> current = domains.domains();
            throw ApiException.emailNotWhitelisted(
                    "Registration accepts only institutional e-mails ("
                    + String.join(", ", current) + ").", current);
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
        return domain != null && domains.domains().contains(domain);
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
}
