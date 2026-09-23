package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Limit;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * DEC-45b - publishes pending outbox rows and leaves failures pending for retry.
 */
@Component
@ConditionalOnProperty(
        prefix = "users.outbox",
        name = "poller-enabled",
        havingValue = "true",
        matchIfMissing = true)
public class OutboxPoller {

    /** Logger for outbox publish outcomes. */
    private static final Logger LOG = LoggerFactory.getLogger(OutboxPoller.class);
    /** Max number of pending rows processed per poll. */
    private static final int BATCH_SIZE = 100;
    /** Max publish attempts before a row is left permanently failed. */
    static final int MAX_ATTEMPTS = 5;

    /** Source of pending outbox rows. */
    private final OutboxRepository outbox;
    /** Kafka client used to publish each row's payload. */
    private final KafkaTemplate<String, String> kafka;

    /**
     * @param outboxRepository source of pending outbox rows
     * @param kafkaTemplate Kafka client used to publish each row's payload
     */
    public OutboxPoller(OutboxRepository outboxRepository, KafkaTemplate<String, String> kafkaTemplate) {
        this.outbox = outboxRepository;
        this.kafka = kafkaTemplate;
    }

    /** Publishes pending rows, retrying failures on the next poll. */
    @Scheduled(fixedDelayString = "${users.outbox.polling-delay:PT3S}")
    @Transactional
    public void publishPending() {
        var pendingEvents = outbox.takeByStatus(OutboxStatus.PENDING, Limit.of(BATCH_SIZE));
        for (var event : pendingEvents) {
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
                return;
            } catch (Exception exception) {
                event.recordFailedAttempt(MAX_ATTEMPTS);
                LOG.warn(
                        "OUTBOX_PUBLISH_FAILED eventId={} topic={} attempts={} status={}",
                        event.getEventId(),
                        event.getDestinationTopic(),
                        event.getAttempts(),
                        event.getStatus(),
                        exception);
            }
        }
    }
}
