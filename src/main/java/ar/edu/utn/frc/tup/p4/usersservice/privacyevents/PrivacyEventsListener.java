package ar.edu.utn.frc.tup.p4.usersservice.privacyevents;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.PrivacyExecutionService;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.PrivacyProducers;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.KafkaEnvelope;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Reads the answers of the other services on {@code privacy.events}:
 * {@code USER_ERASURE_ACKNOWLEDGED} and {@code USER_ERASURE_CONFIRMED}. The
 * producer must be one of the services the execution expects, the execution
 * must exist and the status must be one of the contract; anything else is
 * poison and goes to the dead-letter topic without retries. A repeated answer
 * (same execution, service and phase) changes nothing. Our own events and the
 * other event types of the topic are ignored.
 *
 * <p>Switched on with {@code users.privacy.events.consume-enabled}: the topic
 * is not approved yet.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals"})
@Component
@ConditionalOnProperty(prefix = "users.privacy.events", name = "consume-enabled", havingValue = "true")
public class PrivacyEventsListener {

    /** Answer type: the service received the order. */
    public static final String ACKNOWLEDGED = "USER_ERASURE_ACKNOWLEDGED";

    /** Answer type: the service finished a phase. */
    public static final String CONFIRMED = "USER_ERASURE_CONFIRMED";

    /** Phase used to store acknowledgements. */
    public static final String ACK_PHASE = "ACK";

    /** Logs ids and codes only. */
    private static final Logger LOG = LoggerFactory.getLogger(PrivacyEventsListener.class);

    /** Statuses of the contract. */
    private static final Set<String> STATUSES = Set.of("EXECUTED", "PARTIAL", "BLOCKED_BY_HOLD",
            "NOT_APPLICABLE", "ERROR", "DRY_RUN");

    /** Phases of the contract. */
    private static final Set<String> PHASES = Set.of(PrivacyExecutionService.EXECUTION_PHASE, "EXPIRY");

    /** Reads the record. */
    private final ObjectMapper mapper;

    /** Registers the answers. */
    private final PrivacyExecutionService execution;

    /**
     * @param objectMapper reads the record
     * @param executions   registers the answers
     */
    public PrivacyEventsListener(ObjectMapper objectMapper, PrivacyExecutionService executions) {
        this.mapper = objectMapper;
        this.execution = executions;
    }

    /** @param message the raw record, a JSON envelope */
    @KafkaListener(topics = "${users.privacy.events.topic}", groupId = "users-service-privacy")
    public void consume(String message) {
        JsonNode root = read(message);
        if (root == null) {
            LOG.warn("PRIVACY_EVENT_NOT_PARSED");
            return;
        }
        String type = KafkaEnvelope.text(root.get(KafkaEnvelope.EVENT_TYPE));
        if (!ACKNOWLEDGED.equals(type) && !CONFIRMED.equals(type)) {
            return;
        }
        String producer = PrivacyProducers.normalize(KafkaEnvelope.text(root.get(KafkaEnvelope.PRODUCER)));
        JsonNode payload = root.get(KafkaEnvelope.PAYLOAD);
        if (payload == null || !payload.isObject()) {
            throw PrivacyProducers.poison("payload is not an object");
        }
        UUID executionId = KafkaEnvelope.uuid(KafkaEnvelope.text(payload.get("execution_id")));
        UUID eventId = KafkaEnvelope.uuid(KafkaEnvelope.text(root.get(KafkaEnvelope.EVENT_ID)));
        if (executionId == null || eventId == null) {
            throw PrivacyProducers.poison("execution_id or event_id missing");
        }
        List<String> expected = execution.expectedServices(executionId)
                .orElseThrow(() -> PrivacyProducers.poison("unknown execution"));
        if (producer == null || !expected.contains(producer)
                || execution.localService().equals(producer)) {
            LOG.error("PRIVACY_EVENT_PRODUCER_REJECTED eventId={} executionId={}", eventId, executionId);
            throw PrivacyProducers.poison("producer is not an expected service");
        }
        if (ACKNOWLEDGED.equals(type)) {
            execution.recordResponse(executionId, producer, ACK_PHASE, "ACKNOWLEDGED", null, eventId, null);
            return;
        }
        String phase = KafkaEnvelope.text(payload.get("phase"));
        String status = KafkaEnvelope.text(payload.get("status"));
        if (!PHASES.contains(phase) || !STATUSES.contains(status)) {
            throw PrivacyProducers.poison("phase or status out of contract");
        }
        String counts = payload.hasNonNull("counts") ? payload.get("counts").toString() : null;
        execution.recordResponse(executionId, producer, phase, status, counts, eventId, null);
    }

    private JsonNode read(String message) {
        try {
            return mapper.readTree(message);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

}
