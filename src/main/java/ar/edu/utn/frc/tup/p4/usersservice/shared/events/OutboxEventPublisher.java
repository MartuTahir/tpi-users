package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;

/**
 * DEC-45b - claims and publishes one outbox row per transaction, so a slow
 * or unreachable broker only holds that row's lock and DB connection instead
 * of the whole poll batch's.
 */
@Component
public class OutboxEventPublisher {

    /**
     * What this call did with the row it may have claimed, so the poller can
     * decide whether to keep draining the queue in the same cycle.
     */
    enum PublishOutcome {

        /** Nothing was pending. */
        NOTHING_PENDING,

        /** The claimed row was published. */
        PUBLISHED,

        /** The claimed row failed and stays PENDING for the next poll. */
        RETRY_LATER,

        /** The claimed row failed its last allowed attempt and is now FAILED. */
        ABANDONED
    }

    /** Logger for outbox publish outcomes. */
    private static final Logger LOG = LoggerFactory.getLogger(OutboxEventPublisher.class);

    /** Source of pending outbox rows. */
    private final OutboxRepository outbox;
    /** Kafka client used to publish each row's payload. */
    private final KafkaTemplate<String, String> kafka;
    /** How long a failed row waits before another poll may claim it. */
    private final Duration retryDelay;

    /**
     * @param outboxRepository source of pending outbox rows
     * @param kafkaTemplate Kafka client used to publish each row's payload
     * @param delay how long a failed row waits before the next claim
     */
    public OutboxEventPublisher(
            OutboxRepository outboxRepository,
            KafkaTemplate<String, String> kafkaTemplate,
            @Value("${users.outbox.polling-delay:PT3S}") Duration delay) {
        if (delay == null || delay.isZero() || delay.isNegative()) {
            throw new IllegalArgumentException("retryDelay must be positive");
        }
        this.outbox = outboxRepository;
        this.kafka = kafkaTemplate;
        this.retryDelay = delay;
    }

    /**
     * Claims the oldest due pending row and publishes it.
     *
     * @param maxAttempts max attempts before the row is left permanently failed
     * @return what happened to the claimed row
     */
    @Transactional
    public PublishOutcome publishNext(int maxAttempts) {
        var claimed = outbox.takeByStatus(OutboxStatus.PENDING, Instant.now(), Limit.of(1));
        if (claimed.isEmpty()) {
            return PublishOutcome.NOTHING_PENDING;
        }
        var event = claimed.get(0);
        try {
            kafka.send(
                    event.getDestinationTopic(),
                    event.getMessageKey(),
                    event.getPayload()).get();
            event.markPublished();
            return PublishOutcome.PUBLISHED;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            LOG.warn(
                    "OUTBOX_PUBLISH_INTERRUPTED eventId={} topic={}",
                    event.getEventId(),
                    event.getDestinationTopic());
            return PublishOutcome.RETRY_LATER;
        } catch (Exception exception) {
            event.recordFailedAttempt(maxAttempts);
            if (event.getStatus() == OutboxStatus.PENDING) {
                event.deferUntil(Instant.now().plus(retryDelay));
            }
            LOG.warn(
                    "OUTBOX_PUBLISH_FAILED eventId={} topic={} attempts={} status={}",
                    event.getEventId(),
                    event.getDestinationTopic(),
                    event.getAttempts(),
                    event.getStatus(),
                    exception);
            return event.getStatus() == OutboxStatus.FAILED
                    ? PublishOutcome.ABANDONED
                    : PublishOutcome.RETRY_LATER;
        }
    }
}
