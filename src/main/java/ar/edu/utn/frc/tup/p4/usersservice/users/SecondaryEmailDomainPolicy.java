package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * A backup address cannot be the account email, an institutional domain, or a
 * subdomain of one. The domain list is {@code users.registration.allowed-domains}.
 */
@Component
public class SecondaryEmailDomainPolicy {

    /** Normalized institutional domains, without a leading {@code @}. */
    private final List<String> institutionalDomains;

    /**
     * @param properties registration settings that hold the allowed domains
     */
    public SecondaryEmailDomainPolicy(RegistrationProperties properties) {
        this.institutionalDomains = properties.allowedDomains().stream()
                .map(domain -> domain.trim().toLowerCase(Locale.ROOT).replaceFirst("^@", ""))
                .filter(domain -> !domain.isEmpty())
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
        for (String allowed : institutionalDomains) {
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
