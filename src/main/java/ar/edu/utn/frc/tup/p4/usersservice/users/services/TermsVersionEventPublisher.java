package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.TermsVersionScheduleCancelledPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.TermsVersionScheduledPayload;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * Bundles the outbox publisher and the topic catalogue behind the one
 * DEC-T15 event {@link TermsVersionService} itself emits (on scheduling),
 * so its own constructor doesn't grow past checkstyle's parameter cap.
 * {@link TermsVersionActivationJob} emits the other two events directly -
 * it already sits at that same cap with its own collaborators.
 */
@Component
@SuppressWarnings("PMD.CommentSize")
public class TermsVersionEventPublisher {

    /** Aggregate type used on the published event. */
    private static final String AGGREGATE_TYPE = "terms_version";

    /** Writes the event to the outbox. */
    private final AccountEventPublisher events;

    /** Topic catalogue. */
    private final KafkaTopicsProperties topics;

    /**
     * @param eventPublisher writes the event to the outbox
     * @param topicProperties topic catalogue
     */
    public TermsVersionEventPublisher(AccountEventPublisher eventPublisher, KafkaTopicsProperties topicProperties) {
        this.events = eventPublisher;
        this.topics = topicProperties;
    }

    /**
     * DEC-T15 - gives {@code tpi-notifications} a chance to warn users ahead of
     * {@code effectiveFrom}, instead of the first notice landing the same day
     * the version already activates.
     *
     * @param draft the version that was just scheduled
     * @param effectiveFrom when it is due to become ACTIVE
     * @param enforcementDate from when it will start blocking non-acceptors, or {@code null}
     */
    public void publishScheduled(TermsVersion draft, Instant effectiveFrom, Instant enforcementDate) {
        events.publish(topics.usersEvents(), draft.getId().toString(), "TERMS_VERSION_SCHEDULED", 1,
                AGGREGATE_TYPE, draft.getId(),
                TermsVersionScheduledPayload.of(draft.getVersionCode(), effectiveFrom, enforcementDate));
    }

    /**
     * DEC-T23 - undoes a previously published {@code TERMS_VERSION_SCHEDULED}, so
     * {@code tpi-notifications} can retire or mark stale whatever advance notice it
     * already sent for this version.
     *
     * @param version the version whose SCHEDULED state was just cancelled
     */
    public void publishScheduleCancelled(TermsVersion version) {
        events.publish(topics.usersEvents(), version.getId().toString(), "TERMS_VERSION_SCHEDULE_CANCELLED", 1,
                AGGREGATE_TYPE, version.getId(),
                new TermsVersionScheduleCancelledPayload(version.getVersionCode()));
    }
}
