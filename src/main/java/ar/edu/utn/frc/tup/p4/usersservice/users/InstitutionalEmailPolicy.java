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

    /** Organization policy source; null only in focused unit-test construction. */
    private final OrganizationRepository organizations;

    /**
     * @param organizationRepository organization-specific domain policies
     * @param domainsProvider provider holding the current global institutional domains
     */
    @Autowired
    public InstitutionalEmailPolicy(OrganizationRepository organizationRepository,
                                    InstitutionalDomainsProvider domainsProvider) {
        this.organizations = organizationRepository;
        this.domains = domainsProvider;
    }

    /**
     * Creates the global-policy test variant.
     *
     * @param domainsProvider provider holding current global institutional domains
     */
    public InstitutionalEmailPolicy(InstitutionalDomainsProvider domainsProvider) {
        this.organizations = null;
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
     * Rejects an email outside the selected organization's configured
     * domains.
     *
     * @param email the address to validate
     * @param organizationId org context, or null for global policy
     */
    public void validate(String email, UUID organizationId) {
        if (!isAllowed(email, organizationId)) {
            throw ApiException.emailNotWhitelisted(
                    "El correo debe pertenecer a uno de los dominios permitidos por la organización.");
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
        String domain = EmailDomains.fromEmail(email);
        return domain != null && domains.domains().contains(domain);
    }

    /**
     * Tests an address against the organization's current allow-list for
     * the selected organization.
     *
     * @param email the address to check
     * @param organizationId org context, or null for global policy
     * @return whether the domain is allowed or the list is unrestricted
     */
    public boolean isAllowed(String email, UUID organizationId) {
        if (organizationId == null) {
            return isAllowed(email);
        }
        if (organizations == null) {
            return true;
        }
        Organization organization = organizations.findById(organizationId)
                .orElseThrow(ApiException::routeNotFound);
        List<String> allowed = organization.getAllowedEmailDomains();
        if (allowed.isEmpty()) {
            return true;
        }
        String domain = EmailDomains.fromEmail(email);
        return domain != null && allowed.contains(domain);
    }

}
