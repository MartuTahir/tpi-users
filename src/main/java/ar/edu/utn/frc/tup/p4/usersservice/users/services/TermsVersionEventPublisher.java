package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.TermsVersionEnforcementReachedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.TermsVersionPublishedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.TermsVersionScheduleCancelledPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.TermsVersionScheduledPayload;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * The one place that writes the DEC-T15 terms-version events to the outbox,
 * for both {@link TermsVersionService} (scheduled, schedule cancelled) and
 * {@link TermsVersionActivationJob} (published, enforcement reached). It
 * bundles the outbox publisher and the topic catalogue so neither caller's
 * constructor grows past checkstyle's parameter cap, and so a new event has
 * one obvious home.
 */
@Component
@SuppressWarnings("PMD.CommentSize")
public class TermsVersionEventPublisher {

    /** Aggregate type used on the published event. */
    private static final String AGGREGATE_TYPE = "terms_version";

    /** Schema version of every event published from here. */
    private static final int SCHEMA_VERSION = 1;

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
        publish(draft, "TERMS_VERSION_SCHEDULED",
                TermsVersionScheduledPayload.of(draft.getVersionCode(), effectiveFrom, enforcementDate));
    }

    /**
     * DEC-T23 - undoes a previously published {@code TERMS_VERSION_SCHEDULED}, so
     * {@code tpi-notifications} can retire or mark stale whatever advance notice it
     * already sent for this version.
     *
     * @param version the version whose SCHEDULED state was just cancelled
     * @param cancelledCode the code the launch went out under; the draft no longer holds it
     */
    public void publishScheduleCancelled(TermsVersion version, String cancelledCode) {
        publish(version, "TERMS_VERSION_SCHEDULE_CANCELLED",
                new TermsVersionScheduleCancelledPayload(cancelledCode));
    }

    /**
     * DEC-T15 - the version just went ACTIVE.
     *
     * @param activated the version the activation job just promoted
     */
    public void publishPublished(TermsVersion activated) {
        publish(activated, "TERMS_VERSION_PUBLISHED",
                TermsVersionPublishedPayload.of(
                        activated.getVersionCode(), activated.getEffectiveFrom(), activated.getEnforcementDate()));
    }

    /**
     * DEC-T15 - the ACTIVE version's {@code enforcementDate} has been reached.
     *
     * @param active the ACTIVE version that now blocks non-acceptors
     */
    public void publishEnforcementReached(TermsVersion active) {
        publish(active, "TERMS_VERSION_ENFORCEMENT_REACHED",
                new TermsVersionEnforcementReachedPayload(active.getVersionCode(), active.getEnforcementDate()));
    }

    private void publish(TermsVersion version, String eventType, Object payload) {
        events.publish(topics.usersEvents(), version.getId().toString(), eventType, SCHEMA_VERSION,
                new AccountEventPublisher.EventSource(AGGREGATE_TYPE, version.getId(), null), payload);
    }
}
