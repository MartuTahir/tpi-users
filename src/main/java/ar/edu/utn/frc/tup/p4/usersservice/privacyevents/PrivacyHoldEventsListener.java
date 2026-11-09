package ar.edu.utn.frc.tup.p4.usersservice.privacyevents;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.PrivacyProducers;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.holds.HoldRequestService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.holds.RetentionHoldService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.KafkaEnvelope;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Reads the retention-hold messages of the other services on
 * {@code privacy.events}: {@code RETENTION_HOLD_ACKNOWLEDGED} (activates a
 * hold once every expected service answered) and
 * {@code RETENTION_HOLD_REQUESTED} (a service asks for a hold). The producer
 * must be an expected service of the hold; contract violations are poison.
 */
@SuppressWarnings("PMD.CommentSize")
@Component
@ConditionalOnProperty(prefix = "users.privacy.events", name = "consume-enabled", havingValue = "true")
public class PrivacyHoldEventsListener {

    /** Acknowledgement of a placement. */
    public static final String ACKNOWLEDGED = "RETENTION_HOLD_ACKNOWLEDGED";

    /** A service asks for a hold. */
    public static final String REQUESTED = "RETENTION_HOLD_REQUESTED";

    /** Reads the record. */
    private final ObjectMapper mapper;

    /** Holds. */
    private final RetentionHoldService holds;

    /** Hold requests. */
    private final HoldRequestService requests;

    /**
     * @param objectMapper   reads the record
     * @param holdService    holds
     * @param requestService hold requests
     */
    public PrivacyHoldEventsListener(ObjectMapper objectMapper, RetentionHoldService holdService,
                                     HoldRequestService requestService) {
        this.mapper = objectMapper;
        this.holds = holdService;
        this.requests = requestService;
    }

    /** @param message the raw record, a JSON envelope */
    @KafkaListener(topics = "${users.privacy.events.topic}", groupId = "users-service-privacy-holds")
    public void consume(String message) {
        JsonNode root = read(message);
        if (root == null) {
            return;
        }
        String type = KafkaEnvelope.text(root.get(KafkaEnvelope.EVENT_TYPE));
        if (!ACKNOWLEDGED.equals(type) && !REQUESTED.equals(type)) {
            return;
        }
        String producer = PrivacyProducers.normalize(KafkaEnvelope.text(root.get(KafkaEnvelope.PRODUCER)));
        JsonNode payload = root.get(KafkaEnvelope.PAYLOAD);
        UUID eventId = KafkaEnvelope.uuid(KafkaEnvelope.text(root.get(KafkaEnvelope.EVENT_ID)));
        if (producer == null || payload == null || !payload.isObject() || eventId == null) {
            throw PrivacyProducers.poison("envelope incomplete");
        }
        if (ACKNOWLEDGED.equals(type)) {
            acknowledge(producer, payload);
        } else {
            UUID userId = KafkaEnvelope.uuid(KafkaEnvelope.text(payload.get("user_id")));
            String reason = KafkaEnvelope.text(payload.get("reason_code"));
            if (userId == null || reason == null || reason.isBlank() || reason.length() > PrivacyDtos.CODE_LENGTH) {
                throw PrivacyProducers.poison("hold request incomplete");
            }
            requests.receive(eventId, producer, userId, reason);
        }
    }

    private void acknowledge(String producer, JsonNode payload) {
        UUID holdId = KafkaEnvelope.uuid(KafkaEnvelope.text(payload.get("hold_id")));
        String holdEvent = KafkaEnvelope.text(payload.get("hold_event"));
        if (holdId == null || !RetentionHoldService.PLACED_EVENT.equals(holdEvent)) {
            throw PrivacyProducers.poison("hold acknowledgement incomplete");
        }
        var expected = holds.expectedServices(holdId)
                .orElseThrow(() -> PrivacyProducers.poison("unknown hold"));
        if (!expected.contains(producer) || "users".equals(producer)) {
            throw PrivacyProducers.poison("producer is not an expected service");
        }
        holds.acknowledge(holdId, producer, holdEvent);
    }

    private JsonNode read(String message) {
        try {
            return mapper.readTree(message);
        } catch (JsonProcessingException e) {
            return null;
        }
    }
}
