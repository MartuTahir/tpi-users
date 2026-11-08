package ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Hands the held events (PENDING_PUBLICATION) to the outbox once
 * {@code users.privacy.events.publish-enabled} is on. Safe on several
 * instances: rows are claimed with SKIP LOCKED.
 */
@Component
@ConditionalOnProperty(prefix = "users.privacy.pending-events", name = "enabled",
        havingValue = "true", matchIfMissing = true)
public class PrivacyPendingEventsJob {

    /** Event publisher. */
    private final PrivacyEventPublisher events;

    /** @param publisher event publisher */
    public PrivacyPendingEventsJob(PrivacyEventPublisher publisher) {
        this.events = publisher;
    }

    /** Releases a batch; repeats on the next run until none is left. */
    @Scheduled(initialDelayString = "${users.privacy.pending-events.initial-delay:PT1M}",
            fixedDelayString = "${users.privacy.pending-events.delay:PT30S}")
    public void run() {
        events.releasePending();
    }
}
