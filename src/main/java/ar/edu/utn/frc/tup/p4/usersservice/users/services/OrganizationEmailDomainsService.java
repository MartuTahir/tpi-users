package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.EmailDomains;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AllowedEmailDomainsImpactResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationAllowedEmailDomainsRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.OrganizationEmailDomainsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** Manages organization email-domain settings using only the actor's own scope. */
@Service
public class OrganizationEmailDomainsService {

    /** Effective permission snapshots used to identify and authorize the caller. */
    private final EffectivePermissionService permissions;

    /** Organization settings source. */
    private final OrganizationRepository organizations;

    /** Primary addresses for the scoped impact counts. */
    private final UserRepository users;

    /** Append-only email-domain policy audit. */
    private final OrganizationAuditRecorder audit;

    /**
     * Creates the query service.
     *
     * @param effectivePermissions effective caller permissions
     * @param organizationRepository organization settings source
     * @param userRepository active account email source
     * @param auditRecorder organization email-domain audit writer
     */
    public OrganizationEmailDomainsService(EffectivePermissionService effectivePermissions,
                                           OrganizationRepository organizationRepository,
                                           UserRepository userRepository, OrganizationAuditRecorder auditRecorder) {
        this.permissions = effectivePermissions;
        this.organizations = organizationRepository;
        this.users = userRepository;
        this.audit = auditRecorder;
    }

    /** Reads the caller's organization policy.
     * @param actorId authenticated person
     * @return the policy in the person's organization
     */
    @Transactional(readOnly = true)
    public OrganizationEmailDomainsResponse mine(UUID actorId) {
        Organization organization = authorizedOrganization(actorId, UsersPermissions.ORGANIZATION_READ);
        UUID organizationId = organization.getId();
        return new OrganizationEmailDomainsResponse(organizationId, organization.getAllowedEmailDomains());
    }

    /** Replaces only the caller's own organization policy and records the change.
     * @param actorId authenticated organization person
     * @param request complete replacement list
     * @return saved policy
     */
    @Transactional
    public OrganizationEmailDomainsResponse replaceMine(UUID actorId,
            OrganizationAllowedEmailDomainsRequest request) {
        Organization organization = authorizedOrganization(actorId, UsersPermissions.ORGANIZATION_WRITE);
        List<String> nextDomains = validDomains(request.domains());
        List<String> previousDomains = organization.getAllowedEmailDomains();
        if (!previousDomains.equals(nextDomains)) {
            organization.replaceAllowedEmailDomains(new LinkedHashSet<>(nextDomains));
            organizations.save(organization);
            audit.recordEmailDomains(organization.getId(), actorId, previousDomains, nextDomains);
        }
        return new OrganizationEmailDomainsResponse(organization.getId(), organization.getAllowedEmailDomains());
    }

    /** Counts policy impact without returning account identities or organization names.
     * @param actorId authenticated organization person
     * @param request proposed domain list
     * @return scoped impact counts
     */
    @Transactional(readOnly = true)
    public AllowedEmailDomainsImpactResponse impact(UUID actorId, OrganizationAllowedEmailDomainsRequest request) {
        Organization organization = authorizedOrganization(actorId, UsersPermissions.ORGANIZATION_WRITE);
        List<String> domains = validDomains(request.domains());
        UUID organizationId = organization.getId();
        List<String> activeEmails = users.findActiveEmailsByOrganizationId(organizationId, AccountStatus.ACTIVE);
        long outside = domains.isEmpty() ? 0 : activeEmails.stream()
                .filter(email -> !domains.contains(EmailDomains.fromEmail(email))).count();
        Map<String, Long> elsewhere = new TreeMap<>();
        domains.forEach(domain -> elsewhere.put(domain,
                organizations.countOtherOrganizationsAllowingDomain(organizationId, domain)));
        return new AllowedEmailDomainsImpactResponse(activeEmails.size(), outside, elsewhere);
    }

    private Organization authorizedOrganization(UUID actorId, String requiredPermission) {
        EffectivePermissionService.Snapshot actor = permissions.snapshot(actorId)
                .orElseThrow(ApiException::accessDenied);
        UUID organizationId = actor.organizationId();
        if (organizationId == null || !actor.permissions().contains(requiredPermission)) {
            throw ApiException.accessDenied();
        }
        return organizations.findById(organizationId).orElseThrow(ApiException::routeNotFound);
    }

    private List<String> validDomains(List<String> requested) {
        if (requested == null) {
            throw ApiException.validation("La lista de dominios es obligatoria.");
        }
        List<String> domains = EmailDomains.normalizePolicy(requested);
        if (domains.stream().anyMatch(domain -> !EmailDomains.valid(domain))) {
            throw ApiException.validation("Ingresá una lista de dominios DNS válida.");
        }
        return domains;
    }
}
