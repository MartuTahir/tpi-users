package ar.edu.utn.frc.tup.p4.usersservice.users.listeners;

import ar.edu.utn.frc.tup.p4.usersservice.config.MailDeliveryContractProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.KafkaEnvelope;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.MailDeliveryResultPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventWire;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationDeliveryService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.UUID;

/**
 * Consumes {@code MAIL_DELIVERY_RESULT} (E5) from Notifications. Validates the
 * envelope against the configured contract, dead-letters its own type with an
 * invalid producer or payload and delegates to {@link InvitationDeliveryService},
 * which claims the event id and applies the result to the invitation token.
 *
 * <p>Its own consumer group keeps this contract's offsets and dead-letter
 * decisions apart on the shared listener factory: the group that reads
 * {@code courses.events} must not commit positions for this topic, and a record
 * is parked by the owner of the contract it belongs to. Unknown types and
 * unreadable records are ignored: the topic is shared by every service's mail
 * requests and results, and a record this consumer cannot attribute is not its
 * poison to park.
 */
@SuppressWarnings("PMD.CommentSize") // The shared-topic rationale needs the lines.
@Component
public class MailDeliveryResultListener {

    /** Logs contract decisions; never a token, a link or an address (rule 7). */
    private static final Logger LOG = LoggerFactory.getLogger(MailDeliveryResultListener.class);

    /** Consumer group of the delivery-result listener. */
    private static final String GROUP_ID = "users-service-invitation-delivery";

    /** The only statuses Notifications publishes. */
    private static final Set<String> PUBLISHED_STATUSES = Set.of("SENT", "FAILED", "BOUNCED");

    /** Reads the topic's snake_case wire. */
    private final NotificationEventWire wire;

    /** Expected type, version and producer of E5. */
    private final MailDeliveryContractProperties contract;

    /** Applies the result to the invitation token it belongs to. */
    private final InvitationDeliveryService deliveries;

    /**
     * @param notificationEventWire reads the notifications.events wire
     * @param contractProperties expected delivery-result contract
     * @param invitationDeliveryService claims and applies the result
     */
    public MailDeliveryResultListener(NotificationEventWire notificationEventWire,
                                      MailDeliveryContractProperties contractProperties,
                                      InvitationDeliveryService invitationDeliveryService) {
        this.wire = notificationEventWire;
        this.contract = contractProperties;
        this.deliveries = invitationDeliveryService;
    }

    /**
     * Kafka listener for delivery results. Records that are not JSON cannot be
     * attributed to this contract and are ignored; unknown types are ignored
     * quietly because the topic carries every service's mail traffic; an
     * unsupported version is ignored with a log; an invalid producer or payload
     * of this event type is poison and is not retried; a repeated event id is a
     * no-op inside the delivery service.
     *
     * @param message the raw Kafka record value, a JSON-encoded envelope
     */
    @KafkaListener(topics = "${users.kafka.topics.notifications-events}", groupId = GROUP_ID)
    public void consume(String message) {
        JsonNode root = wire.readTree(message);
        if (root == null) {
            LOG.warn("KAFKA_EVENT_NOT_PARSED topic=notifications.events");
            return;
        }
        if (!contract.eventType().equals(KafkaEnvelope.text(root.get(KafkaEnvelope.EVENT_TYPE)))) {
            // Every E4 this service publishes comes back on this topic: INFO
            // would turn the log into a mirror of the mail outbox.
            LOG.debug("KAFKA_EVENT_UNKNOWN eventId={} eventType={}",
                    KafkaEnvelope.text(root.get(KafkaEnvelope.EVENT_ID)),
                    KafkaEnvelope.text(root.get(KafkaEnvelope.EVENT_TYPE)));
            return;
        }
        if (!KafkaEnvelope.isVersion(root, contract.eventVersion())) {
            LOG.warn("KAFKA_EVENT_VERSION_UNSUPPORTED eventId={} eventType={} eventVersion={}",
                    KafkaEnvelope.text(root.get(KafkaEnvelope.EVENT_ID)),
                    KafkaEnvelope.text(root.get(KafkaEnvelope.EVENT_TYPE)),
                    root.path(KafkaEnvelope.EVENT_VERSION).asText(null));
            return;
        }
        if (!contract.producer().equals(KafkaEnvelope.text(root.get(KafkaEnvelope.PRODUCER)))) {
            LOG.error("KAFKA_EVENT_PRODUCER_INVALID eventId={} eventType={} producer={}",
                    KafkaEnvelope.text(root.get(KafkaEnvelope.EVENT_ID)),
                    KafkaEnvelope.text(root.get(KafkaEnvelope.EVENT_TYPE)),
                    KafkaEnvelope.text(root.get(KafkaEnvelope.PRODUCER)));
            throw new MailDeliveryResultPoisonException("Delivery-result producer does not match the contract");
        }

        UUID eventId = readEventId(root);
        deliveries.handle(eventId, readPayload(root.get(KafkaEnvelope.PAYLOAD)));
    }

    /**
     * @param root parsed event whose type, version and producer already matched
     * @return the event id
     */
    private UUID readEventId(JsonNode root) {
        UUID eventId = KafkaEnvelope.uuid(KafkaEnvelope.text(root.get(KafkaEnvelope.EVENT_ID)));
        if (eventId == null) {
            LOG.error("KAFKA_EVENT_PAYLOAD_INVALID field={}", KafkaEnvelope.EVENT_ID);
            throw new MailDeliveryResultPoisonException("Delivery-result eventId is missing or not a UUID");
        }
        return eventId;
    }

    /**
     * Reads the E5 payload and enforces the contract. Notifications owns the
     * schema, so anything missing or malformed is poison: retrying cannot fix it.
     *
     * @param payload the parsed {@code payload} node
     * @return the validated payload
     */
    // Rule 7 forbids the rejected value in a log and Jackson's message embeds
    // it, so dropping the cause is deliberate: see the catch below.
    @SuppressWarnings({"PMD.PreserveStackTrace", "PMD.CommentSize"})
    private MailDeliveryResultPayload readPayload(JsonNode payload) {
        if (payload == null || !payload.isObject()) {
            throw invalidPayload("payload is not an object");
        }
        MailDeliveryResultPayload result;
        try {
            result = wire.readPayload(payload, MailDeliveryResultPayload.class);
        } catch (JsonProcessingException exception) {
            LOG.error("KAFKA_EVENT_PAYLOAD_INVALID field={} cause={}", KafkaEnvelope.PAYLOAD,
                    exception.getClass().getSimpleName());
            throw new MailDeliveryResultPoisonException("Delivery-result payload cannot be read");
        }
        if (result.mailEventId() == null || result.occurredAt() == null
                || result.recipient() == null || result.recipient().isBlank()
                || !PUBLISHED_STATUSES.contains(result.status())) {
            throw invalidPayload("payload is missing required fields");
        }
        return result;
    }

    private static MailDeliveryResultPoisonException invalidPayload(String reason) {
        LOG.error("KAFKA_EVENT_PAYLOAD_INVALID reason={}", reason);
        return new MailDeliveryResultPoisonException("Delivery result " + reason);
    }
}
