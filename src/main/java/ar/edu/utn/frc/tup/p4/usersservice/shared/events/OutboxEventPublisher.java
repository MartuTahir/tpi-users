package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Publishes committed claim snapshots without holding a database transaction. */
@Component
public class OutboxEventPublisher {
    /** Kafka and MDC key carrying the W3C trace context. */
    private static final String TRACEPARENT_HEADER = "traceparent";

    /** Default wait bound used by direct callers. */
    private static final Duration DEFAULT_SEND_TIMEOUT = Duration.ofMinutes(2);
    /** Default lease used by direct callers. */
    private static final Duration DEFAULT_LEASE_DURATION = Duration.ofMinutes(5);
    /** Component count required by a valid W3C traceparent header. */
    private static final int TRACEPARENT_COMPONENT_COUNT = 4;
    /** Index of the trace flags component in a W3C traceparent header. */
    private static final int TRACEPARENT_FLAGS_INDEX = 3;
    /** Logger for delivery failures, without recording payloads. */
    private static final Logger LOG = LoggerFactory.getLogger(OutboxEventPublisher.class);
    /** Independently transactional claim validation and finalization. */
    private final OutboxDeliveryStore store;
    /** Kafka client for the unchanged event contracts. */
    private final KafkaTemplate<String, String> kafka;
    /** Maximum time to wait for Kafka before the lease can expire. */
    private final Duration sendTimeout;

    /**
     * Creates a publisher with the default send timeout for direct callers.
     *
     * @param deliveryStore short database operations
     * @param kafkaTemplate Kafka publication client
     */
    public OutboxEventPublisher(OutboxDeliveryStore deliveryStore, KafkaTemplate<String, String> kafkaTemplate) {
        this(deliveryStore, kafkaTemplate, DEFAULT_SEND_TIMEOUT, DEFAULT_LEASE_DURATION);
    }

    /**
     * @param deliveryStore short database operations
     * @param kafkaTemplate Kafka publication client
     * @param timeout maximum time to wait for Kafka acknowledgement
     * @param lease lease duration renewed before publication
     */
    @Autowired
    public OutboxEventPublisher(OutboxDeliveryStore deliveryStore, KafkaTemplate<String, String> kafkaTemplate,
            @Value("${users.outbox.send-timeout:PT2M}") Duration timeout,
            @Value("${users.outbox.lease-duration:PT5M}") Duration lease) {
        if (timeout == null || timeout.isNegative() || timeout.isZero() || lease == null
                || timeout.compareTo(lease) >= 0) {
            throw new IllegalArgumentException("Outbox send timeout must be positive and shorter than the lease");
        }
        this.store = deliveryStore;
        this.kafka = kafkaTemplate;
        this.sendTimeout = timeout;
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
        Map<String, String> previousMdc = captureMdc();
        restoreClaimMdc(claim);
        try {
            kafka.send(record(claim))
                    .get(sendTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException exception) {
            LOG.warn("OUTBOX_PUBLISH_INTERRUPTED eventId={} topic={}", claim.eventId(), claim.topic());
            releaseInterruptedClaim(claim);
            return;
        } catch (Exception exception) {
            LOG.warn("OUTBOX_PUBLISH_FAILED eventId={} topic={}", claim.eventId(), claim.topic(), exception);
            store.recordFailure(claim, exception);
            return;
        } finally {
            restoreMdc(previousMdc);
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

    private Map<String, String> captureMdc() {
        Map<String, String> previous = new HashMap<>();
        for (String key : new String[]{"requestId", "traceId", TRACEPARENT_HEADER}) {
            String value = MDC.get(key);
            if (value != null) {
                previous.put(key, value);
            }
        }
        return previous;
    }

    private ProducerRecord<String, String> record(OutboxClaim claim) {
        ProducerRecord<String, String> record =
                new ProducerRecord<>(claim.topic(), claim.messageKey(), claim.payload());
        if (validTraceparent(claim.traceparent())) {
            record.headers().add(new RecordHeader(TRACEPARENT_HEADER, claim.traceparent().getBytes(StandardCharsets.UTF_8)));
        }
        if (claim.requestId() != null && claim.requestId().matches("[A-Za-z0-9._-]{1,64}")) {
            record.headers().add(new RecordHeader("X-Request-Id", claim.requestId().getBytes(StandardCharsets.UTF_8)));
        }
        return record;
    }

    private void restoreClaimMdc(OutboxClaim claim) {
        if (claim.requestId() != null && claim.requestId().matches("[A-Za-z0-9._-]{1,64}")) {
            MDC.put("requestId", claim.requestId());
        }
        if (validTraceparent(claim.traceparent())) {
            MDC.put(TRACEPARENT_HEADER, claim.traceparent());
            MDC.put("traceId", claim.traceparent().split("-")[1]);
        }
    }

    private boolean validTraceparent(String value) {
        if (value == null) {
            return false;
        }
        String[] parts = value.split("-", -1);
        return parts.length == TRACEPARENT_COMPONENT_COUNT
                && parts[0].matches("[0-9a-f]{2}") && !"ff".equals(parts[0])
                && parts[1].matches("[0-9a-f]{32}") && !parts[1].matches("0{32}")
                && parts[2].matches("[0-9a-f]{16}") && !parts[2].matches("0{16}")
                && parts[TRACEPARENT_FLAGS_INDEX].matches("[0-9a-f]{2}");
    }

    private void restoreMdc(Map<String, String> previous) {
        for (String key : new String[]{"requestId", "traceId", TRACEPARENT_HEADER}) {
            String value = previous.get(key);
            if (value == null) {
                MDC.remove(key);
            } else {
                MDC.put(key, value);
            }
        }
    }
}
