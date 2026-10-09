package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Writes the Google link events to the outbox. Every method needs the
 * transaction of the change it reports, so the event and the change commit or
 * roll back together.
 */
@Component
public class GoogleAccountEvents {

    /** Event version for every Google account event. */
    private static final int VERSION = 1;
    /** Aggregate the events belong to. */
    private static final String AGGREGATE = "user";

    /** Writes domain events to the transactional outbox. */
    private final AccountEventPublisher outbox;
    /** Topic names. */
    private final KafkaTopicsProperties topics;

    /**
     * @param accountEventPublisher writes domain events to the outbox
     * @param kafkaTopicsProperties topic names
     */
    public GoogleAccountEvents(AccountEventPublisher accountEventPublisher,
                               KafkaTopicsProperties kafkaTopicsProperties) {
        this.outbox = accountEventPublisher;
        this.topics = kafkaTopicsProperties;
    }

    /**
     * Reports a Google account that was just linked.
     *
     * @param userId           the account that was linked
     * @param googleSub        Google's stable id for the account
     * @param email            the address Google reported
     * @param replacedSecondary the backup address that was released, or {@code null}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void linked(UUID userId, String googleSub, String email, String replacedSecondary) {
        outbox.publish(topics.usersEvents(), userId.toString(), "GOOGLE_ACCOUNT_LINKED", VERSION,
                AGGREGATE, userId,
                new GoogleAccountLinkedPayload(userId.toString(), googleSub, email, replacedSecondary));
    }

    /**
     * Reports a Google account that stopped being linked.
     *
     * @param userId    the account that lost the link
     * @param googleSub Google's stable id for the account that was unlinked
     * @param email     the address Google had reported for it
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void unlinked(UUID userId, String googleSub, String email) {
        outbox.publish(topics.usersEvents(), userId.toString(), "GOOGLE_ACCOUNT_UNLINKED", VERSION,
                AGGREGATE, userId, new GoogleAccountUnlinkedPayload(userId.toString(), googleSub, email));
    }

    /**
     * Reports that the same Google account now has another address.
     *
     * @param userId        the account the Google account is linked to
     * @param googleSub     Google's stable id for the account
     * @param previousEmail the address stored before
     * @param email         the address stored now
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void emailUpdated(UUID userId, String googleSub, String previousEmail, String email) {
        outbox.publish(topics.usersEvents(), userId.toString(), "GOOGLE_ACCOUNT_EMAIL_UPDATED", VERSION,
                AGGREGATE, userId,
                new GoogleAccountEmailUpdatedPayload(userId.toString(), googleSub, previousEmail, email));
    }
}
