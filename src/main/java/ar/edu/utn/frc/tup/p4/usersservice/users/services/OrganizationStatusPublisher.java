package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.organizations.OrganizationStatusStore;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    /** Logs failures by organization id only. */
    private static final Logger LOG = LoggerFactory.getLogger(OrganizationStatusPublisher.class);

    /** Authoritative organization rows. */
    private final OrganizationRepository organizations;
    /** Redis-backed status store. */
    private final OrganizationStatusStore statuses;
    /** Counts writes that failed and were left to the reconciler. */
    private final Counter writeFailures;

    /**
     * Creates the status publisher.
     *
     * @param organizationRepository authoritative organization rows
     * @param statusStore Redis-backed status store
     * @param registry meter registry for the failed-write counter
     */
    public OrganizationStatusPublisher(OrganizationRepository organizationRepository,
                                       OrganizationStatusStore statusStore, MeterRegistry registry) {
        this.organizations = organizationRepository;
        this.statuses = statusStore;
        this.writeFailures = Counter.builder("users.organization.status.write.failures")
                .description("Organization status writes to Redis that failed and wait for the reconciler")
                .register(registry);
    }

    /** Replays every organization at startup; a Redis failure never aborts boot. */
    @Override
    public void run(ApplicationArguments args) {
        organizations.findAll().forEach(this::publishNow);
    }

    /** Publishes an organization state only after its database transaction commits.
     * A failed write is logged and counted, not thrown; the reconciler repairs it.
     *
     * @param organization organization with its new persistent status
     */
    public void publishAfterCommit(Organization organization) {
        UUID organizationId = organization.getId();
        String status = organization.getStatus().name();
        long revision = organization.statusRevision();
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            write(organizationId, status, revision);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                write(organizationId, status, revision);
            }
        });
    }

    // PMD 7.7 does not see the method-reference usage (this::x / X::x).
    @SuppressWarnings("PMD.UnusedPrivateMethod")
    private void publishNow(Organization organization) {
        write(organization.getId(), organization.getStatus().name(), organization.statusRevision());
    }

    private void write(UUID organizationId, String status, long revision) {
        try {
            statuses.write(organizationId, status, revision);
        } catch (RuntimeException e) {
            writeFailures.increment();
            LOG.warn("ORGANIZATION_STATUS_WRITE_FAILED organizationId={} cause={}",
                    organizationId, e.getClass().getSimpleName());
        }
    }
}
