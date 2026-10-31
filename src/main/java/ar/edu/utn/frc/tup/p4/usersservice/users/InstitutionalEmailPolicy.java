package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Validates email addresses against the effective domain policy of their organization. */
@Component
public class InstitutionalEmailPolicy {

    /** Reads the effective domain policy of each organization. */
    private final InstitutionalDomainsProvider domains;

    /**
     * Creates the policy.
     *
     * @param domainsProvider reads the effective domain policy
     */
    @Autowired
    public InstitutionalEmailPolicy(InstitutionalDomainsProvider domainsProvider) {
        this.domains = domainsProvider;
    }

    /** Rejects a non-institutional address when the organization has a non-empty domain list.
     * @param email address to validate
     * @param organizationId organization context
     */
    public void validate(String email, UUID organizationId) {
        validate(email, domains.domains(organizationId));
    }

    /** Validates an email against a domain policy already available to the caller.
     * @param email address to validate
     * @param allowed configured domains
     */
    public void validate(String email, List<String> allowed) {
        List<String> normalized = allowed == null ? List.of() : allowed.stream()
                .filter(domain -> domain != null && !domain.isBlank())
                .map(domain -> domain.trim().toLowerCase(Locale.ROOT))
                .map(domain -> domain.startsWith("@") ? domain.substring(1) : domain)
                .distinct().sorted().toList();
        if (!normalized.isEmpty() && !isDomainAllowed(email, normalized)) {
            throw ApiException.emailNotWhitelisted(
                    "El correo debe pertenecer a uno de los dominios permitidos por la organización.", normalized);
        }
    }

    /** Tests whether a domain is in the current organization policy.
     * @param email address to check
     * @param organizationId organization context, or null for platform identity
     * @return true when unrestricted or the domain is allowed
     */
    public boolean isAllowed(String email, UUID organizationId) {
        List<String> allowed = domains.domains(organizationId);
        return allowed.isEmpty() || isDomainAllowed(email, allowed);
    }

    private static boolean isDomainAllowed(String email, List<String> allowed) {
        String domain = EmailDomains.fromEmail(email);
        return domain != null && allowed.contains(domain);
    }
}
