package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * DEC-45b - claims and publishes one outbox row per transaction, so a slow
 * or unreachable broker only holds that row's lock and DB connection instead
 * of the whole poll batch's.
 */
@Component
public class OutboxEventPublisher {

    /** Logger for outbox publish outcomes. */
    private static final Logger LOG = LoggerFactory.getLogger(OutboxEventPublisher.class);

    /** Source of pending outbox rows. */
    private final OutboxRepository outbox;
    /** Kafka client used to publish each row's payload. */
    private final KafkaTemplate<String, String> kafka;

    /**
     * @param outboxRepository source of pending outbox rows
     * @param kafkaTemplate Kafka client used to publish each row's payload
     */
    public OutboxEventPublisher(OutboxRepository outboxRepository, KafkaTemplate<String, String> kafkaTemplate) {
        this.outbox = outboxRepository;
        this.kafka = kafkaTemplate;
    }

    /**
     * Claims at most one pending row and publishes it, all within its own
     * transaction.
     *
     * @param maxAttempts max attempts before the row is left permanently failed
     * @return true if a row was claimed; false if none was pending
     */
    @Transactional
    boolean publishNext(int maxAttempts) {
        var claimed = outbox.takeByStatus(OutboxStatus.PENDING, Limit.of(1));
        if (claimed.isEmpty()) {
            return false;
        }
        var event = claimed.get(0);
        try {
            kafka.send(
                    event.getDestinationTopic(),
                    event.getMessageKey(),
                    event.getPayload()).get();
            event.markPublished();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            LOG.warn(
                    "OUTBOX_PUBLISH_INTERRUPTED eventId={} topic={}",
                    event.getEventId(),
                    event.getDestinationTopic());
        } catch (Exception exception) {
            event.recordFailedAttempt(maxAttempts);
            LOG.warn(
                    "OUTBOX_PUBLISH_FAILED eventId={} topic={} attempts={} status={}",
                    event.getEventId(),
                    event.getDestinationTopic(),
                    event.getAttempts(),
                    event.getStatus(),
                    exception);
        }
        return true;
    }
}
