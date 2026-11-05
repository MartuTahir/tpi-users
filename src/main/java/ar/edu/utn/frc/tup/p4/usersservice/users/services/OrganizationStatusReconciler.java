package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.OrganizationStatusReconciliationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.locks.OrganizationStatusReconciliationLock;
import ar.edu.utn.frc.tup.p4.usersservice.shared.organizations.OrganizationStatusStore;
import ar.edu.utn.frc.tup.p4.usersservice.shared.organizations.OrganizationStatusStore.WriteResult;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Copies the status of every organization from the database to Redis, so the
 * gateway recovers from a flushed Redis or a post-commit write that failed. The
 * database is the source of truth: the sweep never deletes a key. A Redis lease
 * keeps it on one instance; if two overlap anyway the revision guard in the
 * store makes the writes idempotent. Never throws out of the scheduled job.
 */
@SuppressWarnings("PMD.CommentSize") // one @param per constructor argument
@Component
@ConditionalOnProperty(prefix = "users.organizations.status-reconciliation", name = "enabled",
        havingValue = "true", matchIfMissing = true)
public class OrganizationStatusReconciler {

    /** Logs counts and organization ids only, never a lock token. */
    private static final Logger LOG = LoggerFactory.getLogger(OrganizationStatusReconciler.class);

    /** Authoritative organization rows. */
    private final OrganizationRepository organizations;
    /** Redis-backed status store. */
    private final OrganizationStatusStore statuses;
    /** Shared scheduler lease. */
    private final OrganizationStatusReconciliationLock lock;
    /** Page size. */
    private final int batchSize;
    /** Counts keys that were missing or different and have been rewritten. */
    private final Counter repaired;
    /** Counts writes that failed during a sweep. */
    private final Counter failures;
    /** Epoch seconds of the last sweep that completed without a failure; 0 until the first one. */
    private final AtomicLong lastSuccess = new AtomicLong();
    /** Stamps the last successful sweep. */
    private final Clock clock;

    /**
     * Creates the reconciler.
     * @param organizationRepository authoritative organization rows
     * @param statusStore Redis-backed status store
     * @param reconciliationLock shared scheduler lease
     * @param properties page size
     * @param registry meter registry for the repair, failure and last-success meters
     * @param reconcileClock stamps the last successful sweep
     */
    public OrganizationStatusReconciler(OrganizationRepository organizationRepository,
                                        OrganizationStatusStore statusStore,
                                        OrganizationStatusReconciliationLock reconciliationLock,
                                        OrganizationStatusReconciliationProperties properties,
                                        MeterRegistry registry, Clock reconcileClock) {
        this.organizations = organizationRepository;
        this.statuses = statusStore;
        this.lock = reconciliationLock;
        this.batchSize = properties.batchSize();
        this.clock = reconcileClock;
        this.repaired = Counter.builder("users.organization.status.repaired")
                .description("Organization status keys the reconciler found missing or different and rewrote")
                .register(registry);
        this.failures = Counter.builder("users.organization.status.reconcile.failures")
                .description("Organization status writes that failed during a reconciliation sweep")
                .register(registry);
        Gauge.builder("users.organization.status.reconcile.last.success", lastSuccess, AtomicLong::get)
                .description("Epoch seconds of the last reconciliation sweep that finished without a failure")
                .register(registry);
    }

    /** One sweep over every organization, only while holding the shared Redis lease. */
    @Scheduled(fixedDelayString = "${users.organizations.status-reconciliation.interval:PT30S}")
    public void reconcile() {
        String owner = UUID.randomUUID().toString();
        try {
            if (!lock.acquire(owner)) {
                return;
            }
        } catch (RuntimeException e) {
            LOG.warn("ORGANIZATION_STATUS_RECONCILE_LOCK_UNAVAILABLE cause={}", e.getClass().getSimpleName());
            return;
        }
        try {
            sweep();
        } catch (RuntimeException e) {
            LOG.warn("ORGANIZATION_STATUS_RECONCILE_FAILED cause={}", e.getClass().getSimpleName());
        } finally {
            releaseLease(owner);
        }
    }

    private void sweep() {
        int repairedNow = 0;
        int failedNow = 0;
        int page = 0;
        Page<Organization> current;
        do {
            current = organizations.findAll(PageRequest.of(page++, batchSize, Sort.by("id")));
            for (Organization organization : current) {
                try {
                    if (statuses.write(organization.getId(), organization.getStatus().name(),
                            organization.statusRevision()) == WriteResult.WRITTEN) {
                        repairedNow++;
                    }
                } catch (RuntimeException e) {
                    failedNow++;
                    LOG.warn("ORGANIZATION_STATUS_RECONCILE_ORG_FAILED organizationId={} cause={}",
                            organization.getId(), e.getClass().getSimpleName());
                }
            }
        } while (current.hasNext() && !Thread.currentThread().isInterrupted());
        repaired.increment(repairedNow);
        failures.increment(failedNow);
        if (repairedNow > 0) {
            LOG.info("ORGANIZATION_STATUS_RECONCILED repaired={} failed={}", repairedNow, failedNow);
        }
        if (failedNow == 0) {
            lastSuccess.set(clock.instant().getEpochSecond());
        }
    }

    private void releaseLease(String owner) {
        try {
            lock.release(owner);
        } catch (RuntimeException e) {
            LOG.warn("ORGANIZATION_STATUS_RECONCILE_LOCK_RELEASE_FAILED cause={}", e.getClass().getSimpleName());
        }
    }
}
