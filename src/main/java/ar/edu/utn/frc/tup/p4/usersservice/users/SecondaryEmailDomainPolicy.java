package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.config.SecondaryEmailProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * A backup address cannot be the account email, an institutional domain, or a
 * subdomain of one. The list is the institution's own, from
 * {@link SecondaryEmailProperties}; it is not the self-registration list, so a
 * public provider allowed to register (Gmail) can still be a backup address.
 */
@Component
public class SecondaryEmailDomainPolicy {

    /** The institutional domains, trimmed and lowercased. */
    private final List<String> domains;

    /**
     * @param properties launch configuration holding the institutional domains
     */
    public SecondaryEmailDomainPolicy(SecondaryEmailProperties properties) {
        this.domains = properties.institutionalDomains().stream()
                .filter(domain -> domain != null && !domain.isBlank())
                .map(domain -> domain.trim().toLowerCase(Locale.ROOT))
                .map(domain -> domain.startsWith("@") ? domain.substring(1) : domain)
                .toList();
    }

    /**
     * Rejects an address that cannot be stored as a backup.
     *
     * @param email the normalized address being requested
     * @param accountEmail the account's own address
     */
    public void reject(String email, String accountEmail) {
        if (email == null || email.equals(accountEmail) || institutional(domainOf(email))) {
            throw ApiException.institutionalEmail();
        }
    }

    private boolean institutional(String domain) {
        if (domain == null) {
            return true;
        }
        for (String allowed : domains) {
            if (domain.equals(allowed) || domain.endsWith("." + allowed)) {
                return true;
            }
        }
        return false;
    }

    private static String domainOf(String email) {
        int at = email.lastIndexOf('@');
        if (at < 0 || at == email.length() - 1) {
            return null;
        }
        String domain = email.substring(at + 1).trim().toLowerCase(Locale.ROOT);
        return domain.isEmpty() ? null : domain;
    }
}
