package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxEventPublisher.PublishOutcome;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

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

    /** Max number of pending rows processed per poll. */
    private static final int BATCH_SIZE = 100;
    /** Max publish attempts before a row is left permanently failed. */
    static final int MAX_ATTEMPTS = 20;

    /** Publishes one claimed row per transaction. */
    private final OutboxEventPublisher publisher;

    /**
     * @param eventPublisher publishes one claimed row per transaction
     */
    public OutboxPoller(OutboxEventPublisher eventPublisher) {
        this.publisher = eventPublisher;
    }

    /**
     * Publishes pending rows, one short transaction per row, retrying
     * failures on the next poll. Not itself transactional: holding a single
     * DB transaction open for the whole batch would keep its connection and
     * row locks reserved for as long as every row's Kafka round-trip takes.
     */
    @Scheduled(fixedDelayString = "${users.outbox.polling-delay:PT3S}")
    public void publishPending() {
        for (int processed = 0; processed < BATCH_SIZE; processed++) {
            PublishOutcome outcome = publisher.publishNext(MAX_ATTEMPTS);
            // A row that just failed is still the OLDEST pending one, so going
            // on would re-claim it and burn every remaining attempt inside this
            // same cycle instead of waiting for the next poll. Stop here: the
            // next scheduled pass retries it with a fresh attempt.
            if (outcome == PublishOutcome.NOTHING_PENDING
                    || outcome == PublishOutcome.RETRY_LATER
                    || Thread.currentThread().isInterrupted()) {
                return;
            }
        }
    }
}
