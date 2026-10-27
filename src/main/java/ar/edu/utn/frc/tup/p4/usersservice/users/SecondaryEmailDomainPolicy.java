package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.config.SecondaryEmailProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * A backup address cannot be the account email, an institutional domain, or a
 * subdomain of one. The list is the institution's own, from
 * {@link SecondaryEmailProperties}; it is not the self-registration list, so a
 * public provider allowed to register (Gmail) can still be a backup address.
 */
@Component
public class SecondaryEmailDomainPolicy {

    /** Logs the effective list once at startup. */
    private static final Logger LOG = LoggerFactory.getLogger(SecondaryEmailDomainPolicy.class);

    /** The normalized global institutional domains. */
    private final List<String> globalDomains;

    /** Organization-specific institutional domains; null only in focused tests. */
    private final OrganizationRepository organizations;

    /**
     * @param organizationRepository organization-specific domain policies
     * @param properties launch configuration holding the global institutional domains
     */
    @Autowired
    public SecondaryEmailDomainPolicy(OrganizationRepository organizationRepository,
                                      SecondaryEmailProperties properties) {
        this.organizations = organizationRepository;
        this.globalDomains = properties.institutionalDomains();
        LOG.info("SECONDARY_EMAIL_INSTITUTIONAL_DOMAINS domains={}", globalDomains);
    }

    /**
     * Creates the global-policy test variant.
     *
     * @param properties launch configuration holding the global institutional domains
     */
    public SecondaryEmailDomainPolicy(SecondaryEmailProperties properties) {
        this.organizations = null;
        this.globalDomains = properties.institutionalDomains();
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

    /**
     * Rejects an address that cannot be linked through Google. Unlike a backup
     * address it may be the account's own: a person whose main e-mail is a Gmail
     * links that same Gmail, which then is not stored as a backup.
     *
     * @param email the normalized address Google reported
     * @param organizationId the account organization, or null for global policy
     */
    public void rejectForGoogle(String email, UUID organizationId) {
        if (email == null || institutional(domainOf(email), organizationId)) {
            throw ApiException.institutionalEmail();
        }
    }

    /**
     * Rejects a Google address under the global policy, for callers without an organization.
     *
     * @param email the normalized address Google reported
     */
    public void rejectForGoogle(String email) {
        rejectForGoogle(email, null);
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
            return globalDomains;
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
