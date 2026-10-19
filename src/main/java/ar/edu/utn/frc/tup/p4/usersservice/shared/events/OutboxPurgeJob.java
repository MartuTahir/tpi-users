package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.config.OutboxPurgeProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.locks.OutboxPurgeLock;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/**
 * Deletes outbox rows published longer ago than the configured retention.
 * Only PUBLISHED rows are removed, so pending, claimed, failed and parked events
 * are never touched. Runs in short batches on one instance at a time, guarded by
 * a Redis lease that is revalidated before every batch.
 */
@Component
@ConditionalOnProperty(prefix = "users.outbox.purge", name = "enabled",
        havingValue = "true", matchIfMissing = true)
public class OutboxPurgeJob {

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

    /** Deletes published rows older than the retention, holding the lease. */
    @Scheduled(fixedDelayString = "${users.outbox.purge.interval:PT1H}")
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
            long total = deleteBatches(owner, cutoff);
            if (total > 0) {
                LOG.info("OUTBOX_PURGED rows={} cutoff={}", total, cutoff);
            }
        } catch (RuntimeException failure) {
            // The next run retries: everything still older than the cutoff is picked up again.
            LOG.warn("OUTBOX_PURGE_FAILED cutoff={}", cutoff, failure);
        } finally {
            releaseLease(owner);
        }
    }

    private long deleteBatches(String owner, Instant cutoff) {
        int batch = properties.batchSize();
        long total = 0;
        int deleted;
        do {
            if (!lock.renew(owner)) {
                LOG.warn("OUTBOX_PURGE_LOCK_LOST rows={}", total);
                return total;
            }
            deleted = outbox.deletePublishedBefore(cutoff, batch);
            total += deleted;
            // Counted per batch: deleted rows count even if a later batch fails.
            purgedEvents.increment(deleted);
        } while (deleted == batch);
        return total;
    }

    private void releaseLease(String owner) {
        try {
            lock.release(owner);
        } catch (RuntimeException failure) {
            LOG.warn("OUTBOX_PURGE_LOCK_RELEASE_FAILED", failure);
        }
    }
}
