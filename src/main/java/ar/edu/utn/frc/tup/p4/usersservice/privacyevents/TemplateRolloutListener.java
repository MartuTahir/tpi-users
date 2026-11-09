package ar.edu.utn.frc.tup.p4.usersservice.privacyevents;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.PrivacyProducers;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.automation.TemplateRolloutService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.KafkaEnvelope;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

/**
 * Reads {@code RETENTION_TEMPLATE_APPLIED} on {@code privacy.events} and, on
 * a schedule, announces the rollouts that stayed incomplete for too long.
 */
@SuppressWarnings("PMD.CommentSize")
@Component
@ConditionalOnProperty(prefix = "users.privacy.events", name = "consume-enabled", havingValue = "true")
public class TemplateRolloutListener {

    /** The answer of a service. */
    public static final String APPLIED = "RETENTION_TEMPLATE_APPLIED";

    /** Days a rollout may wait for the services. */
    private static final Duration MAX_WAIT = Duration.ofDays(7);

    /** Reads the record. */
    private final ObjectMapper mapper;

    /** Rollouts. */
    private final TemplateRolloutService rollouts;

    /**
     * @param objectMapper reads the record
     * @param service      rollouts
     */
    public TemplateRolloutListener(ObjectMapper objectMapper, TemplateRolloutService service) {
        this.mapper = objectMapper;
        this.rollouts = service;
    }

    /** @param message the raw record, a JSON envelope */
    @KafkaListener(topics = "${users.privacy.events.topic}", groupId = "users-service-privacy-templates")
    public void consume(String message) {
        JsonNode root = read(message);
        if (root == null || !APPLIED.equals(KafkaEnvelope.text(root.get(KafkaEnvelope.EVENT_TYPE)))) {
            return;
        }
        String producer = PrivacyProducers.normalize(KafkaEnvelope.text(root.get(KafkaEnvelope.PRODUCER)));
        JsonNode payload = root.get(KafkaEnvelope.PAYLOAD);
        if (producer == null || payload == null || !payload.isObject() || !rollouts.isWaitedFor(producer)) {
            throw PrivacyProducers.poison("producer is not an integrated service");
        }
        UUID templateId = KafkaEnvelope.uuid(KafkaEnvelope.text(payload.get("template_id")));
        if (templateId == null) {
            throw PrivacyProducers.poison("template_id missing");
        }
        rollouts.recordApplied(templateId, producer);
    }

    /** Announces the rollouts that stayed incomplete. */
    @Scheduled(initialDelayString = "${users.privacy.templates.rollout-initial-delay:PT30M}",
            fixedDelayString = "${users.privacy.templates.rollout-delay:PT6H}")
    public void failStale() {
        rollouts.failStale(MAX_WAIT);
    }

    private JsonNode read(String message) {
        try {
            return mapper.readTree(message);
        } catch (JsonProcessingException e) {
            return null;
        }
    }
}
