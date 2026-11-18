package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.security.AgentTokenRevoker;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher.EventSource;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.AdministratorGuard;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.LastOrgAdminRule;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.UUID;

/** Performs organization creation and lifecycle transitions. */
// Checkstyle requires a tag for each constructor dependency, exceeding PMD's comment size cap.
@SuppressWarnings("PMD.CommentSize")
@Service
public class OrganizationLifecycleService {

    /** Organization persistence. */
    private final OrganizationRepository organizations;
    /** Account identifiers affected by suspension. */
    private final UserRepository users;
    /** Session and refresh-family revocation boundary. */
    private final EphemeralTokenService ephemeral;
    /** Transactional event outbox writer. */
    private final AccountEventPublisher events;
    /** Kafka topic names. */
    private final KafkaTopicsProperties topics;
    /** Live organization state publisher. */
    private final OrganizationStatusPublisher statuses;
    /** Qualification of existing active organization administrators. */
    private final AdministratorGuard administrators;
    /** Revokes the agent tokens of a suspended organization. */
    private final AgentTokenRevoker agentTokens;

    /**
     * Creates the lifecycle service.
     *
     * @param organizationRepository organization persistence
     * @param userRepository account identifiers by organization
     * @param ephemeralTokenService session revocation boundary
     * @param eventPublisher transactional event outbox writer
     * @param topicProperties Kafka topic names
     * @param statusPublisher live organization state publisher
     * @param administratorGuard organization administrator qualification
     * @param agentTokenRevoker revokes agent tokens when the organization is suspended
     */
    public OrganizationLifecycleService(OrganizationRepository organizationRepository,
                                        UserRepository userRepository,
                                        EphemeralTokenService ephemeralTokenService,
                                        AccountEventPublisher eventPublisher,
                                        KafkaTopicsProperties topicProperties,
                                        OrganizationStatusPublisher statusPublisher,
                                        AdministratorGuard administratorGuard,
                                        AgentTokenRevoker agentTokenRevoker) {
        this.agentTokens = agentTokenRevoker;
        this.organizations = organizationRepository;
        this.users = userRepository;
        this.ephemeral = ephemeralTokenService;
        this.events = eventPublisher;
        this.topics = topicProperties;
        this.statuses = statusPublisher;
        this.administrators = administratorGuard;
    }

    /** Whether the organization already has an active administrator that qualifies as its ORG_ADMIN.
     *
     * @param organizationId organization to inspect
     * @return true when at least one administrator qualifies
     */
    public boolean hasQualifyingAdministrator(UUID organizationId) {
        return administrators.states(organizationId).stream().anyMatch(LastOrgAdminRule.AdminState::qualifies);
    }

    /** Creates an organization once per slug and publishes its initial live state.
     *
     * @param slug immutable organization slug
     * @param name display name
     * @return the created or previously persisted organization
     */
    @Transactional
    public Organization create(String slug, String name) {
        Organization organization = organizations.findBySlug(slug).orElseGet(() ->
                organizations.saveAndFlush(Organization.create(slug, name)));
        statuses.publishAfterCommit(organization);
        return organization;
    }

    /** Suspends an organization and closes its sessions and refresh families.
     *
     * @param organizationId organization to suspend
     * @return true when the status changed
     */
    @Transactional
    public boolean suspend(UUID organizationId) {
        Organization organization = organizations.findByIdForUpdate(organizationId)
                .orElseThrow(ApiException::routeNotFound);
        if (organization.getStatus() == Organization.Status.SUSPENDED) {
            return false;
        }
        List<UUID> affectedUsers = users.findActiveIdsByOrganizationId(organizationId);
        organization.suspend();
        organizations.save(organization);
        statuses.publishAfterCommit(organization);
        publishPermissionInvalidation(organizationId);
        afterCommit(() -> affectedUsers.forEach(ephemeral::deleteSession));
        agentTokens.revokeAllForOrganization(organizationId, AgentTokenRevoker.Reason.ORGANIZATION_SUSPENDED);
        return true;
    }

    /** Reactivates an organization; users must create new sessions to enter it.
     *
     * @param organizationId organization to reactivate
     * @return true when the status changed
     */
    @Transactional
    public boolean reactivate(UUID organizationId) {
        Organization organization = organizations.findByIdForUpdate(organizationId)
                .orElseThrow(ApiException::routeNotFound);
        if (organization.getStatus() == Organization.Status.ACTIVE) {
            return false;
        }
        organization.activate();
        organizations.save(organization);
        statuses.publishAfterCommit(organization);
        publishPermissionInvalidation(organizationId);
        return true;
    }

    private void publishPermissionInvalidation(UUID organizationId) {
        events.publish(topics.usersEvents(), organizationId.toString(), "PERMISSIONS_CHANGED", 1,
                new EventSource("organization", organizationId, organizationId),
                new PermissionsChangedPayload("organization", organizationId.toString()));
    }

    private void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    /** Payload that tells permission consumers to evict an organization's cache.
     *
     * @param scope invalidation scope
     * @param organizationId affected organization
     */
    public record PermissionsChangedPayload(String scope, String organizationId) { }
}
