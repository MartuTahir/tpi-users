package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/** Backfills lifecycle events after the Redis organization status publisher has run. */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public final class OrganizationLifecycleEventBackfillRunner implements ApplicationRunner {

    /** Startup failures are logged without stopping Users from starting. */
    private static final Logger LOG = LoggerFactory.getLogger(OrganizationLifecycleEventBackfillRunner.class);

    /** Source of organization identifiers. */
    private final OrganizationRepository organizations;
    /** Idempotent per-organization outbox publisher. */
    private final OrganizationLifecycleEventBackfillService backfill;

    /**
     * Creates the startup runner.
     *
     * @param organizationRepository authoritative organization rows
     * @param backfillService transactional lifecycle event backfill
     */
    public OrganizationLifecycleEventBackfillRunner(OrganizationRepository organizationRepository,
                                                      OrganizationLifecycleEventBackfillService backfillService) {
        this.organizations = organizationRepository;
        this.backfill = backfillService;
    }

    /** Attempts every organization independently so an outbox failure cannot stop Redis publication or startup. */
    @Override
    public void run(ApplicationArguments args) {
        List<UUID> organizationIds;
        try {
            organizationIds = organizations.findAll().stream().map(Organization::getId).toList();
        } catch (RuntimeException exception) {
            LOG.warn("ORGANIZATION_LIFECYCLE_EVENT_BACKFILL_FAILED cause={}",
                    exception.getClass().getSimpleName());
            return;
        }

        for (UUID organizationId : organizationIds) {
            try {
                backfill.publishIfNeeded(organizationId);
            } catch (RuntimeException exception) {
                LOG.warn("ORGANIZATION_LIFECYCLE_EVENT_BACKFILL_FAILED organizationId={} cause={}",
                        organizationId, exception.getClass().getSimpleName());
            }
        }
    }
}
