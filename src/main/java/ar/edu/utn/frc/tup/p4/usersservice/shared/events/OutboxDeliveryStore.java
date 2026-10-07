package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Short, independently committed database operations for leased outbox delivery. */
@Component
public class OutboxDeliveryStore {

    /** Terminal delivery failures that require operator review. */
    private static final Logger LOG = LoggerFactory.getLogger(OutboxDeliveryStore.class);

    /** Persistence of claims and delivery results. */
    private final OutboxRepository outbox;
    /** Time allowed for a worker to deliver a claimed row. */
    private final Duration leaseDuration;
    /** Delay after the first recorded failure. */
    private final Duration retryBaseDelay;
    /** Upper bound on exponential retry delays. */
    private final Duration retryMaxDelay;
    /** Maximum recorded Kafka failures before an event is parked. */
    private final int maxAttempts;

    /**
     * @param repository outbox persistence
     * @param lease positive lease duration
     * @param base positive initial retry delay
     * @param maximum maximum retry delay, at least the base delay
     * @param attemptLimit maximum Kafka failures before parking
     */
    public OutboxDeliveryStore(OutboxRepository repository,
            @Value("${users.outbox.lease-duration:PT5M}") Duration lease,
            @Value("${users.outbox.retry-base-delay:${users.outbox.polling-delay:PT3S}}") Duration base,
            @Value("${users.outbox.retry-max-delay:PT5M}") Duration maximum,
            @Value("${users.outbox.max-attempts:20}") int attemptLimit) {
        if (lease == null || lease.isNegative() || lease.isZero()
                || base == null || base.isNegative() || base.isZero()
                || maximum == null || maximum.compareTo(base) < 0
                || attemptLimit <= 0) {
            throw new IllegalArgumentException(
                    "Outbox lease and retry delays must be positive, maximum must cover base, and max attempts must be positive");
        }
        this.outbox = repository;
        this.leaseDuration = lease;
        this.retryBaseDelay = base;
        this.retryMaxDelay = maximum;
        this.maxAttempts = attemptLimit;
    }

    /**
     * Locks only eligible heads of message keys and durably leases a bounded batch.
     * No external I/O occurs here. The proxy commits before returning snapshots.
     *
     * @param batchSize maximum number of rows to claim
     * @return immutable snapshots of the claimed rows
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public List<OutboxClaim> claimBatch(int batchSize) {
        Instant now = Instant.now();
        return outbox.takeEligible(now, Limit.of(batchSize)).stream().map(event -> {
            UUID token = UUID.randomUUID();
            event.claim(token, now.plus(leaseDuration));
            return new OutboxClaim(event.getOutboxId(), event.getEventId(), event.getDestinationTopic(),
                    event.getMessageKey(), event.getPayload(), token);
        }).toList();
    }

    /**
     * Rechecks queued snapshots just before publication, without retaining a lock.
     *
     * @param claim snapshot whose lease must still be current and unexpired
     * @return whether this worker still owns a valid lease
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public boolean isOwned(OutboxClaim claim) {
        return outbox.hasActiveLease(claim.outboxId(), claim.leaseToken(), Instant.now());
    }

    /**
     * Refreshes a valid lease; the proxy commits before Kafka publication begins.
     *
     * @param claim snapshot whose token must still own an unexpired claim
     * @return whether the lease was renewed
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean renewLease(OutboxClaim claim) {
        return outbox.lockOwned(claim.outboxId(), claim.leaseToken(), Instant.now()).map(event -> {
            Instant now = Instant.now();
            // A lease may expire while this transaction waits for the row lock.
            if (!event.getLeaseUntil().isAfter(now)) {
                return false;
            }
            event.claim(claim.leaseToken(), now.plus(leaseDuration));
            return true;
        }).orElse(false);
    }

    /**
     * Releases an unfinished claim without counting a Kafka failure or adding backoff.
     * Token fencing also permits safe cleanup of expired, unreclaimed claims.
     *
     * @param claim snapshot whose token must still own the claimed row
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void releaseClaim(OutboxClaim claim) {
        outbox.lockClaim(claim.outboxId(), claim.leaseToken()).ifPresent(event -> event.releaseClaim());
    }

    /**
     * Acknowledges only the current owner; a reclaimed or expired lease is ignored.
     *
     * @param claim snapshot acknowledged by Kafka
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markPublished(OutboxClaim claim) {
        outbox.lockOwned(claim.outboxId(), claim.leaseToken(), Instant.now()).ifPresent(event -> event.markPublished());
    }

    /**
     * Records an owned Kafka failure and retries or parks at the configured limit.
     *
     * @param claim snapshot whose Kafka publication failed
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void scheduleRetry(OutboxClaim claim) {
        outbox.lockOwned(claim.outboxId(), claim.leaseToken(), Instant.now()).ifPresent(event -> {
            event.recordFailedAttempt();
            if (event.getAttempts() >= maxAttempts) {
                event.park();
                LOG.error("OUTBOX_EVENT_PARKED eventId={} topic={} attempts={}",
                        event.getEventId(), event.getDestinationTopic(), event.getAttempts());
            } else {
                event.deferUntil(Instant.now().plus(retryDelay(event.getAttempts())));
            }
        });
    }

    private Duration retryDelay(int attempts) {
        Duration delay = retryBaseDelay;
        for (int exponent = 1; exponent < attempts && delay.compareTo(retryMaxDelay) < 0; exponent++) {
            // Cap before doubling to avoid overflow and unbounded exponent work.
            delay = delay.compareTo(retryMaxDelay.minus(delay)) >= 0 ? retryMaxDelay : delay.multipliedBy(2);
        }
        return delay;
    }
}
