package ar.edu.utn.frc.tup.p4.usersservice.privacyevents;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.PrivacyProducers;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.automation.InactivityService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.KafkaEnvelope;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.UUID;

/**
 * Reads {@code INACTIVITY_WARNING_DELIVERED} on {@code privacy.events}: the
 * notification service says whether the warning was SENT, BOUNCED or had NO_EMAIL.
 * Only the notification service may say it; only a SENT warning can ever expire.
 */
@SuppressWarnings("PMD.CommentSize")
@Component
@ConditionalOnProperty(prefix = "users.privacy.events", name = "consume-enabled", havingValue = "true")
public class InactivityListener {

    /** The answer. */
    public static final String DELIVERED = "INACTIVITY_WARNING_DELIVERED";

    /** The only producer of the answer. */
    private static final String NOTIFICATIONS = "notifications";

    /** Delivery statuses of the contract. */
    private static final Set<String> STATUSES = Set.of("SENT", "BOUNCED", "NO_EMAIL");

    /** Reads the record. */
    private final ObjectMapper mapper;

    /** Records the delivery. */
    private final InactivityService inactivity;

    /**
     * @param objectMapper reads the record
     * @param service      records the delivery
     */
    public InactivityListener(ObjectMapper objectMapper, InactivityService service) {
        this.mapper = objectMapper;
        this.inactivity = service;
    }

    /** @param message the raw record, a JSON envelope */
    @KafkaListener(topics = "${users.privacy.events.topic}", groupId = "users-service-privacy-inactivity")
    public void consume(String message) {
        JsonNode root = read(message);
        if (root == null || !DELIVERED.equals(KafkaEnvelope.text(root.get(KafkaEnvelope.EVENT_TYPE)))) {
            return;
        }
        String producer = PrivacyProducers.normalize(KafkaEnvelope.text(root.get(KafkaEnvelope.PRODUCER)));
        JsonNode payload = root.get(KafkaEnvelope.PAYLOAD);
        if (!NOTIFICATIONS.equals(producer) || payload == null || !payload.isObject()) {
            throw PrivacyProducers.poison("producer is not the notification service");
        }
        UUID warningId = KafkaEnvelope.uuid(KafkaEnvelope.text(payload.get("warning_id")));
        String delivery = KafkaEnvelope.text(payload.get("delivery_status"));
        if (warningId == null || !STATUSES.contains(delivery)) {
            throw PrivacyProducers.poison("warning or status out of contract");
        }
        inactivity.recordDelivery(warningId, delivery);
    }

    private JsonNode read(String message) {
        try {
            return mapper.readTree(message);
        } catch (JsonProcessingException e) {
            return null;
        }
    }
}
