package ar.edu.utn.frc.tup.p4.usersservice.privacyevents;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.PrivacyProducers;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.rectification.RectificationService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.KafkaEnvelope;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Reads {@code DATA_RECTIFIED} on {@code privacy.events}: the answer of a
 * service to a rectification, with a status for each item. The producer must
 * be an expected service of the execution; anything out of contract is poison.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals"})
@Component
@ConditionalOnProperty(prefix = "users.privacy.events", name = "consume-enabled", havingValue = "true")
public class PrivacyRectificationListener {

    /** The answer of a service. */
    public static final String RECTIFIED = "DATA_RECTIFIED";

    /** Statuses a service may report for the whole execution. */
    private static final Set<String> STATUSES = Set.of("EXECUTED", "NOT_APPLICABLE", "PARTIAL", "ERROR");

    /** Statuses a service may report for one item. */
    private static final Set<String> ITEM_STATUSES = Set.of("APPLIED", "NOT_APPLICABLE", "REJECTED", "ERROR");

    /** Reads the record. */
    private final ObjectMapper mapper;

    /** Records the answers. */
    private final RectificationService rectifications;

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /**
     * @param objectMapper reads the record
     * @param service      records the answers
     * @param jdbcTemplate JDBC access
     */
    public PrivacyRectificationListener(ObjectMapper objectMapper, RectificationService service,
                                        JdbcTemplate jdbcTemplate) {
        this.mapper = objectMapper;
        this.rectifications = service;
        this.jdbc = jdbcTemplate;
    }

    /** @param message the raw record, a JSON envelope */
    @KafkaListener(topics = "${users.privacy.events.topic}", groupId = "users-service-privacy-rectification")
    public void consume(String message) {
        JsonNode root = read(message);
        if (root == null || !RECTIFIED.equals(KafkaEnvelope.text(root.get(KafkaEnvelope.EVENT_TYPE)))) {
            return;
        }
        String producer = PrivacyProducers.normalize(KafkaEnvelope.text(root.get(KafkaEnvelope.PRODUCER)));
        JsonNode payload = root.get(KafkaEnvelope.PAYLOAD);
        if (producer == null || payload == null || !payload.isObject()) {
            throw PrivacyProducers.poison("envelope incomplete");
        }
        UUID executionId = KafkaEnvelope.uuid(KafkaEnvelope.text(payload.get("execution_id")));
        String status = KafkaEnvelope.text(payload.get("status"));
        if (executionId == null || !STATUSES.contains(status)) {
            throw PrivacyProducers.poison("execution or status out of contract");
        }
        List<String> expected = rectifications.expectedServices(executionId)
                .orElseThrow(() -> PrivacyProducers.poison("unknown execution"));
        if (!expected.contains(producer) || "users".equals(producer)) {
            throw PrivacyProducers.poison("producer is not an expected service");
        }
        for (JsonNode item : payload.path("items")) {
            String itemStatus = KafkaEnvelope.text(item.get("status"));
            UUID itemId = KafkaEnvelope.uuid(KafkaEnvelope.text(item.get("item_id")));
            if (itemId == null || !ITEM_STATUSES.contains(itemStatus)) {
                throw PrivacyProducers.poison("item out of contract");
            }
            jdbc.update("UPDATE data_request_items i JOIN privacy_executions e ON e.data_request_id = "
                    + "i.data_request_id SET i.status = ? WHERE i.id = ? AND e.id = ? AND i.data_key LIKE ?",
                    itemStatus, itemId.toString(), executionId.toString(), producer + ".%");
        }
        rectifications.recordResponse(executionId, producer, status);
    }

    private JsonNode read(String message) {
        try {
            return mapper.readTree(message);
        } catch (JsonProcessingException e) {
            return null;
        }
    }
}
