package ar.edu.utn.frc.tup.p4.usersservice.shared.notifications;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Requests outgoing mail by writing mail-request events to the outbox. This
 * service does not render e-mails: the notifications service owns the
 * templates and renders the HTML from the {@code variables} handed off here.
 */
@Component
@SuppressWarnings("PMD.CommentSize")
public class NotificationEventPublisher {

    /** Writes mail-request events to the transactional outbox. */
    private final AccountEventPublisher outbox;
    /** Kafka topic names used when publishing mail-request events. */
    private final KafkaTopicsProperties topics;

    /**
     * A mail request handed off to the notifications service. Field names
     * mirror the {@code MailRequestedPayload} contract it deserializes into.
     * A null correlation id is omitted, so mails that predate it keep their
     * original shape.
     *
     * @param to recipient address
     * @param variables template variables the notifications service fills in
     * @param correlationId identifier delivery results come back with, or null
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MailRequestedPayload(String to, Map<String, Object> variables, String correlationId) {
        /**
         * Rejects a payload with a missing recipient or variables map.
         *
         * @param to recipient address
         * @param variables template variables
         * @param correlationId identifier delivery results come back with
         */
        public MailRequestedPayload {
            Objects.requireNonNull(to, "to is required");
            Objects.requireNonNull(variables, "variables is required");
        }
    }

    /**
     * @param accountEventPublisher writes mail-request events to the outbox
     * @param kafkaTopicsProperties Kafka topic names for mail-request events
     */
    public NotificationEventPublisher(
            AccountEventPublisher accountEventPublisher,
            KafkaTopicsProperties kafkaTopicsProperties) {
        this.outbox = accountEventPublisher;
        this.topics = kafkaTopicsProperties;
    }

    /**
     * Writes a mail-request event for {@code type} to the outbox for {@code userId}.
     *
     * @param type email type to request
     * @param userId user the notification belongs to
     * @param to recipient address
     * @param variables template variables
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void send(EmailType type, UUID userId, String to, Map<String, Object> variables) {
        send(type, "user", userId, to, variables);
    }

    /**
     * Writes a mail request associated with an aggregate that is not a user.
     * This is used when an e-mail must be sent before the recipient has an
     * account, such as a whitelist registration invitation.
     *
     * @param type email type to request
     * @param aggregateType aggregate category associated with the request
     * @param aggregateId aggregate identifier and Kafka partitioning key
     * @param to recipient address
     * @param variables template variables
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void send(EmailType type, String aggregateType, UUID aggregateId,
                     String to, Map<String, Object> variables) {
        send(type, aggregateType, aggregateId, null, to, variables);
    }

    /**
     * Writes a mail request correlated with an aggregate, for flows whose
     * delivery results come back identified by that correlation id (E4:
     * course invitations, {@code correlationId} = {@code rosterEntryId}).
     *
     * @param type email type to request
     * @param aggregateType aggregate category associated with the request
     * @param aggregateId aggregate identifier and Kafka partitioning key
     * @param correlationId identifier the delivery result will quote back
     * @param to recipient address
     * @param variables template variables
     */
    @SuppressWarnings("PMD.CommentSize") // 2 @param entries push past the 6-line cap
    @Transactional(propagation = Propagation.MANDATORY)
    public void send(EmailType type, String aggregateType, UUID aggregateId, String correlationId,
                     String to, Map<String, Object> variables) {
        outbox.publish(
                topics.notificationsEvents(),
                aggregateId.toString(),
                type.eventType(),
                1,
                aggregateType,
                aggregateId,
                new MailRequestedPayload(to, variables, correlationId));
    }
}
