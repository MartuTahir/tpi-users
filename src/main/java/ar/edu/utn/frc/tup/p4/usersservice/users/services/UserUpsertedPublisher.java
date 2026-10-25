package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.UserUpsertedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.springframework.stereotype.Component;

/**
 * The one place that writes {@code USER_UPSERTED} to the outbox, so the callers
 * that activate or change an account share one payload and one rule: ADMIN
 * accounts are never published. It joins the caller's transaction, so the event
 * leaves only if the change commits.
 */
@Component
public class UserUpsertedPublisher {

    /** Event contract name. */
    private static final String EVENT_TYPE = "USER_UPSERTED";

    /** Schema version of the event. */
    private static final int SCHEMA_VERSION = 1;

    /** Aggregate type used on the published event. */
    private static final String AGGREGATE_TYPE = "user";

    /** Writes the event to the outbox. */
    private final AccountEventPublisher events;

    /** Topic catalogue. */
    private final KafkaTopicsProperties topics;

    /**
     * @param eventPublisher writes the event to the outbox
     * @param topicProperties topic catalogue
     */
    public UserUpsertedPublisher(AccountEventPublisher eventPublisher, KafkaTopicsProperties topicProperties) {
        this.events = eventPublisher;
        this.topics = topicProperties;
    }

    /**
     * Publishes the current state of {@code user}, unless it is an ADMIN.
     *
     * @param user the account as it stands after the change
     */
    public void publish(User user) {
        if (user.getRole() == Role.ADMIN) {
            return;
        }
        events.publish(topics.usersEvents(), user.getId().toString(), EVENT_TYPE, SCHEMA_VERSION,
                AGGREGATE_TYPE, user.getId(),
                new UserUpsertedPayload(user.getId().toString(), user.getFirstNames(), user.getLastNames(),
                        user.getRole().name(), user.getAccountStatus().name()));
    }
}
