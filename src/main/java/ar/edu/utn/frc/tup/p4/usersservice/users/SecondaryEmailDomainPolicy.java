package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * A backup address cannot be the account email, an institutional domain, or a
 * subdomain of one. The domain list comes from
 * {@link InstitutionalDomainsProvider}, so a Backoffice change applies without
 * a redeploy.
 */
@Component
public class SecondaryEmailDomainPolicy {

    /** The current institutional domains, from the provider. */
    private final InstitutionalDomainsProvider globalDomains;

    /** Organization-specific institutional domains; null only in focused tests. */
    private final OrganizationRepository organizations;

    /**
     * @param organizationRepository organization-specific domain policies
     * @param domainsProvider provider holding the current global institutional domains
     */
    @Autowired
    public SecondaryEmailDomainPolicy(OrganizationRepository organizationRepository,
                                      InstitutionalDomainsProvider domainsProvider) {
        this.organizations = organizationRepository;
        this.globalDomains = domainsProvider;
    }

    /**
     * Creates the global-policy test variant.
     *
     * @param domainsProvider provider holding current global institutional domains
     */
    public SecondaryEmailDomainPolicy(InstitutionalDomainsProvider domainsProvider) {
        this.organizations = null;
        this.globalDomains = domainsProvider;
    }

    /**
     * Rejects an address that cannot be stored as a backup.
     *
     * @param email the normalized address being requested
     * @param accountEmail the account's own address
     */
    public void reject(String email, String accountEmail) {
        reject(email, accountEmail, null);
    }

    /** Rejects a backup address that belongs to the account or an institutional domain.
     * @param email the requested backup address
     * @param accountEmail the account's primary address
     * @param organizationId the account organization, or null for global policy
     */
    public void reject(String email, String accountEmail, UUID organizationId) {
        if (email == null || email.equals(accountEmail) || institutional(domainOf(email), organizationId)) {
            throw ApiException.institutionalEmail();
        }
    }

    private boolean institutional(String domain, UUID organizationId) {
        if (domain == null) {
            return true;
        }
        for (String allowed : domains(organizationId)) {
            if (domain.equals(allowed) || domain.endsWith("." + allowed)) {
                return true;
            }
        }
        return false;
    }

    private List<String> domains(UUID organizationId) {
        if (organizationId == null || organizations == null) {
            return globalDomains.domains();
        }
        return organizations.findById(organizationId).map(Organization::getAllowedEmailDomains).orElse(List.of());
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
