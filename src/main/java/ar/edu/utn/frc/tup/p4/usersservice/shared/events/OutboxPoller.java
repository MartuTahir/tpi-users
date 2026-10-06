package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/** DEC-45b - leases a bounded batch, then publishes after the claim commit. */
@Component
@ConditionalOnProperty(prefix = "users.outbox", name = "poller-enabled", havingValue = "true", matchIfMissing = true)
public class OutboxPoller {

    /** Logger for persistence failures, which remain recoverable by lease expiry. */
    private static final Logger LOG = LoggerFactory.getLogger(OutboxPoller.class);
    /** Short claim transaction collaborator. */
    private final OutboxDeliveryStore store;
    /** Nontransactional Kafka publication collaborator. */
    private final OutboxEventPublisher publisher;
    /** Maximum number of events leased per cycle. */
    private final int batchSize;

    /**
     * @param deliveryStore short claim and finalization operations
     * @param eventPublisher publishes committed snapshots
     * @param size positive maximum rows per poll
     */
    public OutboxPoller(OutboxDeliveryStore deliveryStore, OutboxEventPublisher eventPublisher,
            @Value("${users.outbox.batch-size:100}") int size) {
        if (size <= 0) {
            throw new IllegalArgumentException("Outbox batch size must be positive");
        }
        this.store = deliveryStore;
        this.publisher = eventPublisher;
        this.batchSize = size;
    }

    /** Publishes ordered key heads outside a database transaction. */
    @Scheduled(fixedDelayString = "${users.outbox.polling-delay:PT3S}")
    public void publishPending() {
        if (Thread.currentThread().isInterrupted()) {
            return;
        }
        List<OutboxClaim> claims = store.claimBatch(batchSize);
        for (int index = 0; index < claims.size(); index++) {
            if (Thread.currentThread().isInterrupted()) {
                releaseRemaining(claims, index);
                return;
            }
            OutboxClaim claim = claims.get(index);
            try {
                publisher.publish(claim);
            } catch (RuntimeException exception) {
                LOG.warn("OUTBOX_DELIVERY_DEFERRED eventId={}", claim.eventId(), exception);
            }
            if (Thread.currentThread().isInterrupted()) {
                releaseRemaining(claims, index);
                return;
            }
        }
    }

    private void releaseRemaining(List<OutboxClaim> claims, int firstUnfinished) {
        Thread.interrupted();
        try {
            for (OutboxClaim claim : claims.subList(firstUnfinished, claims.size())) {
                try {
                    // Releasing the current row again is safe if the publisher cleaned it.
                    store.releaseClaim(claim);
                } catch (RuntimeException exception) {
                    LOG.warn("OUTBOX_RELEASE_FAILED eventId={}", claim.eventId(), exception);
                }
            }
        } finally {
            Thread.currentThread().interrupt();
        }
    }
}
