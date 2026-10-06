package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Publishes committed claim snapshots without holding a database transaction. */
@Component
public class OutboxEventPublisher {

    /** Logger for delivery failures, without recording payloads. */
    private static final Logger LOG = LoggerFactory.getLogger(OutboxEventPublisher.class);
    /** Independently transactional claim validation and finalization. */
    private final OutboxDeliveryStore store;
    /** Kafka client for the unchanged event contracts. */
    private final KafkaTemplate<String, String> kafka;

    /**
     * @param deliveryStore short database operations
     * @param kafkaTemplate Kafka publication client
     */
    public OutboxEventPublisher(OutboxDeliveryStore deliveryStore, KafkaTemplate<String, String> kafkaTemplate) {
        this.store = deliveryStore;
        this.kafka = kafkaTemplate;
    }

    /**
     * Waits for Kafka outside MySQL, then finalizes through a separate proxy.
     * On interruption cleanup releases the claim; lease expiry remains the fallback.
     *
     * @param claim immutable, committed publication snapshot
     */
    @Transactional(propagation = Propagation.NEVER)
    public void publish(OutboxClaim claim) {
        if (!store.renewLease(claim)) {
            return;
        }
        try {
            kafka.send(claim.topic(), claim.messageKey(), claim.payload()).get();
        } catch (InterruptedException exception) {
            LOG.warn("OUTBOX_PUBLISH_INTERRUPTED eventId={} topic={}", claim.eventId(), claim.topic());
            releaseInterruptedClaim(claim);
            return;
        } catch (Exception exception) {
            LOG.warn("OUTBOX_PUBLISH_FAILED eventId={} topic={}", claim.eventId(), claim.topic(), exception);
            store.scheduleRetry(claim);
            return;
        }
        // Failed acknowledgement leaves the lease recoverable.
        // Kafka may receive a duplicate after expiry.
        store.markPublished(claim);
    }

    private void releaseInterruptedClaim(OutboxClaim claim) {
        // Allow database cleanup, then restore interruption even if cleanup fails.
        Thread.interrupted();
        try {
            store.releaseClaim(claim);
        } catch (RuntimeException exception) {
            LOG.warn("OUTBOX_RELEASE_FAILED eventId={}", claim.eventId(), exception);
        } finally {
            Thread.currentThread().interrupt();
        }
    }
}
