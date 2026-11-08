package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OrganizationEventType;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/** Writes each organization's lifecycle state to the outbox once per transition. */
@Service
public class OrganizationLifecycleEventBackfillService {

    /** Authoritative organization rows. */
    private final OrganizationRepository organizations;
    /** Writes lifecycle events through the transactional outbox. */
    private final OrganizationAuditRecorder audit;

    /**
     * Creates the lifecycle event backfill service.
     *
     * @param organizationRepository authoritative organization rows
     * @param auditRecorder organization lifecycle event writer
     */
    public OrganizationLifecycleEventBackfillService(OrganizationRepository organizationRepository,
                                                       OrganizationAuditRecorder auditRecorder) {
        this.organizations = organizationRepository;
        this.audit = auditRecorder;
    }

    /** Publishes a missing lifecycle state with no signup domains (unrestricted).
     *
     * @param organizationId organization to reconcile
     */
    @Transactional
    public void publishIfNeeded(UUID organizationId) {
        publishIfNeeded(organizationId, List.of());
    }

    /** Publishes a missing lifecycle state while holding the organization row lock.
     * The marker update and outbox insert commit or roll back together.
     *
     * @param organizationId organization to reconcile
     * @param allowedEmailDomains signup domains announced by a creation event
     */
    @Transactional
    public void publishIfNeeded(UUID organizationId, List<String> allowedEmailDomains) {
        Organization organization = organizations.findByIdForUpdate(organizationId).orElse(null);
        if (organization == null || organization.getLifecyclePublishedStatus() == organization.getStatus()) {
            return;
        }

        Organization.Status previous = organization.getLifecyclePublishedStatus();
        Organization.Status current = organization.getStatus();
        organization.markLifecyclePublishedStatus();

        if (previous == null && current == Organization.Status.ACTIVE) {
            audit.publishCreated(organization, allowedEmailDomains);
        } else if (current == Organization.Status.SUSPENDED) {
            audit.publishStatus(organizationId, current, OrganizationEventType.ORGANIZATION_SUSPENDED);
        } else {
            audit.publishStatus(organizationId, current, OrganizationEventType.ORGANIZATION_REACTIVATED);
        }
    }
}
