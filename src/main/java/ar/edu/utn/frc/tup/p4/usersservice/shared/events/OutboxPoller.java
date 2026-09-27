package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxEventPublisher.PublishOutcome;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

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
        // Ids tried in this poll. A failed row stays the oldest PENDING one, so
        // the next claim has to skip it: otherwise this loop would re-claim it
        // and burn every remaining attempt before the cycle ends. Skipping it
        // leaves that one attempt for the next scheduled poll and lets the rows
        // behind it publish now.
        Set<UUID> excludedIds = new HashSet<>();
        for (int processed = 0; processed < BATCH_SIZE; processed++) {
            PublishOutcome outcome = publisher.publishNext(MAX_ATTEMPTS, excludedIds);
            if (outcome == PublishOutcome.NOTHING_PENDING
                    || Thread.currentThread().isInterrupted()) {
                return;
            }
        }
    }
}
