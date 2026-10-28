package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.OrganizationResourcePolicy;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Applies Users' resource-organization policy using persisted rows and gateway context. */
@Component
@SuppressWarnings("PMD.CommentSize")
public class OrganizationResourceGuard implements OrganizationResourcePolicy {

    /** Compatibility scope for service callers that predate organization headers. */
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    /** Logger recording only the service id of a legacy, context-free read. */
    private static final Logger LOG = LoggerFactory.getLogger(OrganizationResourceGuard.class);

    /** Persisted owners used to compare actor and resource organization. */
    private final UserRepository users;

    /** Current support grant authority, checked for every support read. */
    private final SupportGrantService supportGrants;

    /**
     * Creates the request guard.
     *
     * @param userRepository persisted user rows
     * @param supportGrantService current support grant authority
     */
    public OrganizationResourceGuard(UserRepository userRepository, SupportGrantService supportGrantService) {
        this.users = userRepository;
        this.supportGrants = supportGrantService;
    }

    /**
     * Requires a person actor whose organization matches the gateway context.
     * A platform actor may act in an organization only through a current support session.
     *
     * @param principal gateway-validated person
     * @return organization scope, or null for the platform namespace
     */
    public UUID requireReadableActor(GatewayPrincipal principal) {
        requirePerson(principal);
        User actor = users.findByIdAndDeletedAtIsNull(principal.id()).orElseThrow(ApiException::routeNotFound);
        UUID contextOrganization = principal.organizationId();
        if (Objects.equals(actor.getOrganizationId(), contextOrganization)) {
            return contextOrganization;
        }
        if (actor.getOrganizationId() == null && contextOrganization != null) {
            supportGrants.currentGrantForSession(principal.id(), contextOrganization, principal.sessionId());
            return contextOrganization;
        }
        throw ApiException.routeNotFound();
    }

    /** Resolves the caller's own account namespace, allowing a support user to read their platform profile.
     * @param principal gateway-validated person
     * @return the persisted account organization, or null for a platform account
     */
    public UUID requireReadableOwnAccount(GatewayPrincipal principal) {
        requirePerson(principal);
        User actor = users.findByIdAndDeletedAtIsNull(principal.id()).orElseThrow(ApiException::routeNotFound);
        UUID contextOrganization = principal.organizationId();
        if (Objects.equals(actor.getOrganizationId(), contextOrganization)) {
            return contextOrganization;
        }
        if (actor.getOrganizationId() == null && contextOrganization != null) {
            supportGrants.currentGrantForSession(principal.id(), contextOrganization, principal.sessionId());
            return null;
        }
        throw ApiException.routeNotFound();
    }

    /**
     * Requires an ordinary organization account for a write operation.
     * Temporary platform support sessions are read-only.
     *
     * @param principal gateway-validated person
     * @return the actor's organization
     */
    public UUID requireWritableOrganizationActor(GatewayPrincipal principal) {
        requirePerson(principal);
        User actor = users.findByIdAndDeletedAtIsNull(principal.id()).orElseThrow(ApiException::routeNotFound);
        if (actor.getOrganizationId() == null || !actor.getOrganizationId().equals(principal.organizationId())) {
            throw ApiException.accessDenied();
        }
        return actor.getOrganizationId();
    }

    /**
     * Requires the authenticated person row to match its own context for a self-service write.
     * This permits a platform user to update their own platform account, while support stays read-only.
     *
     * @param principal gateway-validated person
     * @return the actor's organization scope, or null for a platform account
     */
    public UUID requireWritableOwnAccount(GatewayPrincipal principal) {
        requirePerson(principal);
        User actor = users.findByIdAndDeletedAtIsNull(principal.id()).orElseThrow(ApiException::routeNotFound);
        if (!Objects.equals(actor.getOrganizationId(), principal.organizationId())) {
            throw ApiException.accessDenied();
        }
        return actor.getOrganizationId();
    }

    /**
     * Requires the requested user row to belong to the authenticated person's scope.
     *
     * @param principal gateway-validated caller
     * @param userId persisted user identifier
     * @return the resolved organization scope
     */
    @Override
    public UUID requireReadableTarget(GatewayPrincipal principal, UUID userId) {
        UUID organizationId = requireReadableScope(principal);
        users.findByOrganizationIdAndIdAndDeletedAtIsNull(organizationId, userId)
                .orElseThrow(ApiException::routeNotFound);
        return organizationId;
    }

    /**
     * Resolves the organization a read of several accounts is limited to. A person
     * reads in its own context (a platform account in the platform namespace, or in
     * an organization through a current support session); a service reads in the
     * organization it asserts with {@code ?organization_id=}, or in the logged legacy
     * TUP scope when it sends none.
     *
     * @param principal gateway-validated caller
     * @return the organization scope, or null for the platform namespace
     */
    public UUID requireReadableScope(GatewayPrincipal principal) {
        return person(principal) ? requireReadableActor(principal) : serviceScope(principal);
    }

    /**
     * Resolves the account behind a profile or Git author read. A person keeps the
     * ordinary organization check. A service token carries no organization (the
     * gateway injects {@code X-Organization-Id} for persons only), so the TUP
     * fallback answered 404 for every account of another organization and a
     * practical attempt of such a student could never start. A service without
     * context therefore reads by global id, like the permission lookup; the
     * route still requires the profile or Git author scope, and a platform
     * account stays unreadable to services.
     *
     * @param principal gateway-validated caller
     * @param userId persisted user identifier
     * @return the target account's organization
     */
    public UUID requireProfileTarget(GatewayPrincipal principal, UUID userId) {
        if (person(principal) || principal != null && principal.organizationId() != null) {
            return requireReadableTarget(principal, userId);
        }
        if (principal == null || !principal.isService()) {
            throw ApiException.accessDenied();
        }
        return users.findByIdAndDeletedAtIsNull(userId)
                .map(User::getOrganizationId)
                .orElseThrow(ApiException::routeNotFound);
    }

    /** {@inheritDoc} */
    @Override
    public List<UUID> existingUserIds(UUID organizationId, Collection<UUID> candidateIds) {
        if (candidateIds.isEmpty()) {
            return List.of();
        }
        return users.findByOrganizationIdAndIdInAndDeletedAtIsNull(organizationId, candidateIds).stream()
                .map(User::getId).toList();
    }

    /**
     * Resolves the subject of the service-only permission snapshot endpoint by its global account ID.
     * The consumer compares the returned organization with its resource organization.
     *
     * @param principal gateway-validated service caller
     * @param userId permission subject identifier
     * @return the persisted subject organization, or null for a platform subject
     */
    public UUID requirePermissionTarget(GatewayPrincipal principal, UUID userId) {
        if (principal == null || !principal.isService()) {
            throw ApiException.accessDenied();
        }
        User target = users.findByIdAndDeletedAtIsNull(userId).orElseThrow(ApiException::routeNotFound);
        return target.getOrganizationId();
    }

    /**
     * Requires a target user row in the actor's organization before a mutation.
     *
     * @param principal gateway-validated person
     * @param userId persisted user identifier
     * @return the actor's organization
     */
    public UUID requireWritableTarget(GatewayPrincipal principal, UUID userId) {
        UUID organizationId = requireWritableOrganizationActor(principal);
        users.findByOrganizationIdAndIdAndDeletedAtIsNull(organizationId, userId)
                .orElseThrow(ApiException::routeNotFound);
        return organizationId;
    }

    /**
     * Resolves the organization scope for an authenticated person read such as audit or whitelist.
     *
     * @param principal gateway-validated person
     * @return the organization scope, or null for platform-only records
     */
    public UUID requireReadableOrganization(GatewayPrincipal principal) {
        return requireReadableActor(principal);
    }

    /** Requires a tenant-scoped read; platform-only callers do not acquire TUP data by fallback.
     * @param principal gateway-validated person
     * @return the validated organization identifier
     */
    public UUID requireReadableTenant(GatewayPrincipal principal) {
        UUID organizationId = requireReadableActor(principal);
        if (organizationId == null) {
            throw ApiException.accessDenied();
        }
        return organizationId;
    }

    private UUID serviceScope(GatewayPrincipal principal) {
        if (principal == null || !principal.isService()) {
            throw ApiException.accessDenied();
        }
        if (principal.organizationId() != null) {
            return principal.organizationId();
        }
        LOG.warn("Service {} read a user without organization_id; using legacy TUP scope", principal.serviceId());
        return TUP_ID;
    }

    private static boolean person(GatewayPrincipal principal) {
        return principal != null && principal.isPerson();
    }

    private static void requirePerson(GatewayPrincipal principal) {
        if (!person(principal) || principal.id() == null) {
            throw ApiException.accessDenied();
        }
    }
}
