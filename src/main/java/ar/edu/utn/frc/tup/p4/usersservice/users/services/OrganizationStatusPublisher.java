package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.organizations.OrganizationStatusStore;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

/** Publishes committed organization status changes to the shared Redis cache. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class OrganizationStatusPublisher implements ApplicationRunner {

    /** Authoritative organization rows. */
    private final OrganizationRepository organizations;
    /** Redis-backed status store. */
    private final OrganizationStatusStore statuses;

    /**
     * Creates the status publisher.
     *
     * @param organizationRepository authoritative organization rows
     * @param statusStore Redis-backed status store
     */
    public OrganizationStatusPublisher(OrganizationRepository organizationRepository,
                                       OrganizationStatusStore statusStore) {
        this.organizations = organizationRepository;
        this.statuses = statusStore;
    }

    @Override
    public void run(ApplicationArguments args) {
        organizations.findAll().forEach(this::publishNow);
    }

    /** Publishes an organization state only after its database transaction commits.
     *
     * @param organization organization with its new persistent status
     */
    public void publishAfterCommit(Organization organization) {
        UUID organizationId = organization.getId();
        String status = organization.getStatus().name();
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            statuses.write(organizationId, status);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                statuses.write(organizationId, status);
            }
        });
    }

    // PMD 7.7 does not see the method-reference usage (this::x / X::x).
    @SuppressWarnings("PMD.UnusedPrivateMethod")
    private void publishNow(Organization organization) {
        statuses.write(organization.getId(), organization.getStatus().name());
    }
}
