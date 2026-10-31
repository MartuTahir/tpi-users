package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Rejects backup and social addresses that belong to the organization's domain policy. */
@Component
public class SecondaryEmailDomainPolicy {

    /** Reads the effective domain policy of each organization. */
    private final InstitutionalDomainsProvider domains;

    /**
     * Creates the policy.
     *
     * @param domainsProvider reads the effective domain policy
     */
    @Autowired
    public SecondaryEmailDomainPolicy(InstitutionalDomainsProvider domainsProvider) {
        this.domains = domainsProvider;
    }

    /**
     * Rejects a backup address that is missing, equal to the account address or institutional.
     *
     * @param email backup address to validate
     * @param accountEmail primary address of the same account
     * @param organizationId organization context
     */
    public void reject(String email, String accountEmail, UUID organizationId) {
        if (email == null || email.equals(accountEmail) || institutional(domainOf(email), organizationId)) {
            throw ApiException.institutionalEmail();
        }
    }

    /**
     * Rejects a social address that is missing or institutional.
     *
     * @param email social address to validate
     * @param organizationId organization context
     */
    public void rejectForGoogle(String email, UUID organizationId) {
        if (email == null || institutional(domainOf(email), organizationId)) {
            throw ApiException.institutionalEmail();
        }
    }

    private boolean institutional(String domain, UUID organizationId) {
        if (domain == null) {
            return true;
        }
        List<String> configured = domains.domains(organizationId);
        return configured.stream().anyMatch(allowed -> domain.equals(allowed) || domain.endsWith("." + allowed));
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
