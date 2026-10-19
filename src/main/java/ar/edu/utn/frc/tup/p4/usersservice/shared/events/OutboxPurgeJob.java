package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.config.OutboxPurgeProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.locks.OutboxPurgeLock;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Deletes PUBLISHED outbox rows older than the retention, in bounded batches.
 * A Redis lease, renewed before each batch, keeps it on one instance; a run
 * stops on a slow batch or after maxBatchesPerRun. A rare overlap between
 * instances is safe: the delete is idempotent and only touches expired
 * PUBLISHED rows, so pending, claimed, failed and parked events are never hit.
 */
@Component
@ConditionalOnProperty(prefix = "users.outbox.purge", name = "enabled",
        havingValue = "true", matchIfMissing = true)
public class OutboxPurgeJob implements SchedulingConfigurer {

    /** Logs counts and the cutoff only, never a payload or a lock token. */
    private static final Logger LOG = LoggerFactory.getLogger(OutboxPurgeJob.class);

    /** Outbox persistence. */
    private final OutboxRepository outbox;

    /** Shared scheduler lease. */
    private final OutboxPurgeLock lock;

    /** Retention and batch size. */
    private final OutboxPurgeProperties properties;

    /** Existing UTC clock. */
    private final Clock clock;

    /** Counts outbox rows deleted by the purge. */
    private final Counter purgedEvents;

    /**
     * @param outboxRepository outbox persistence
     * @param purgeLock shared scheduler lease
     * @param purgeProperties retention and batch size
     * @param purgeClock existing UTC clock
     * @param registry meter registry for the purged-events counter
     */
    public OutboxPurgeJob(OutboxRepository outboxRepository, OutboxPurgeLock purgeLock,
                          OutboxPurgeProperties purgeProperties, Clock purgeClock, MeterRegistry registry) {
        this.outbox = outboxRepository;
        this.lock = purgeLock;
        this.properties = purgeProperties;
        this.clock = purgeClock;
        this.purgedEvents = Counter.builder("users.outbox.events.purged")
                .description("Published outbox events deleted after the retention period")
                .register(registry);
    }

    /**
     * Schedules the purge with the bound interval, the single source of truth.
     * @param registrar Spring's scheduled task registrar
     */
    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(this::purge, properties.interval());
    }

    /** Deletes published rows older than the retention, holding the lease. */
    public void purge() {
        String owner = UUID.randomUUID().toString();
        try {
            if (!lock.acquire(owner)) {
                LOG.info("OUTBOX_PURGE_LOCK_UNAVAILABLE");
                return;
            }
        } catch (RuntimeException failure) {
            LOG.warn("OUTBOX_PURGE_LOCK_UNAVAILABLE", failure);
            return;
        }
        Instant cutoff = clock.instant().minus(properties.retention());
        try {
            Outcome outcome = deleteBatches(owner, cutoff);
            if (outcome.rows() > 0) {
                LOG.info("OUTBOX_PURGED rows={} cutoff={} capped={}", outcome.rows(), cutoff, outcome.capped());
            }
        } catch (RuntimeException failure) {
            // The next run retries: everything still older than the cutoff is picked up again.
            LOG.warn("OUTBOX_PURGE_FAILED cutoff={}", cutoff, failure);
        } finally {
            releaseLease(owner);
        }
    }

    // No pause between batches: the purge shares Spring's two-thread scheduler
    // with the outbox poller, and sleeping would hold one of those threads.
    // The per-run cap bounds the work instead; the next run continues.
    private Outcome deleteBatches(String owner, Instant cutoff) {
        int batch = properties.batchSize();
        Duration slow = properties.lockTtl().dividedBy(2);
        long total = 0;
        for (int batches = 0; batches < properties.maxBatchesPerRun(); batches++) {
            if (!lock.renew(owner)) {
                LOG.warn("OUTBOX_PURGE_LOCK_LOST rows={}", total);
                return new Outcome(total, false);
            }
            Instant started = clock.instant();
            int deleted = outbox.deletePublishedBefore(cutoff, batch);
            Duration elapsed = Duration.between(started, clock.instant());
            total += deleted;
            // Counted per batch: deleted rows count even if a later batch fails.
            purgedEvents.increment(deleted);
            if (elapsed.compareTo(slow) >= 0) {
                // Half the lease is gone: another batch could outlive it.
                LOG.warn("OUTBOX_PURGE_BATCH_SLOW rows={} elapsedMs={}", deleted, elapsed.toMillis());
                return new Outcome(total, false);
            }
            // A short batch means nothing older is left. An exact multiple of the
            // batch size costs one extra, empty DELETE, by design.
            if (deleted < batch) {
                return new Outcome(total, false);
            }
        }
        return new Outcome(total, true);
    }

    private void releaseLease(String owner) {
        try {
            lock.release(owner);
        } catch (RuntimeException failure) {
            LOG.warn("OUTBOX_PURGE_LOCK_RELEASE_FAILED", failure);
        }
    }

    /**
     * What one run deleted.
     * @param rows rows deleted
     * @param capped whether the run stopped at maxBatchesPerRun
     */
    private record Outcome(long rows, boolean capped) { }
}
