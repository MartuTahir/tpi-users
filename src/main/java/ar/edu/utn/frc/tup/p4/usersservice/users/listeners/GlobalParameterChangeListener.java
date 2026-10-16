package ar.edu.utn.frc.tup.p4.usersservice.users.listeners;

import ar.edu.utn.frc.tup.p4.usersservice.config.BackofficeClientProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.GlobalParameterContractProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.KafkaEventMapper;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ParameterChangedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsRefresher;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consumes {@code GLOBAL_CONFIGURATION_CHANGED} from Backoffice as an
 * invalidation hint only. The broker does not authenticate producers, so the
 * event's value is never applied: a matching event triggers the authenticated
 * Backoffice read, and only that answer changes the domains. A forged event
 * can at most cause one extra read. Each instance has its own consumer group,
 * so every replica gets the hint, and it starts from the latest offset because
 * the startup read already covers what happened before.
 */
@SuppressWarnings("PMD.CommentSize") // The trust boundary needs the lines.
@Component
public class GlobalParameterChangeListener {

    /** Logs contract decisions; never the value, the token or an e-mail. */
    private static final Logger LOG = LoggerFactory.getLogger(GlobalParameterChangeListener.class);

    /** Consumer group of this instance: a fixed prefix plus a random suffix. */
    static final String GROUP_ID = "users-service-parameters-#{T(java.util.UUID).randomUUID()}";

    /** Deserializes the raw Kafka record in snake_case. */
    private final ObjectMapper mapper;

    /** Expected type, version and producer of the event. */
    private final GlobalParameterContractProperties contract;

    /** Holds the domain parameter key. */
    private final BackofficeClientProperties backoffice;

    /** Reads the parameter from Backoffice and reconciles the cache. */
    private final InstitutionalDomainsRefresher refresher;

    /**
     * @param objectMapper deserializes the raw Kafka record
     * @param contractProperties expected event contract
     * @param backofficeProperties holds the domain parameter key
     * @param domainsRefresher reads the parameter and reconciles the cache
     */
    public GlobalParameterChangeListener(ObjectMapper objectMapper,
                                         GlobalParameterContractProperties contractProperties,
                                         BackofficeClientProperties backofficeProperties,
                                         InstitutionalDomainsRefresher domainsRefresher) {
        this.mapper = KafkaEventMapper.snakeCase(objectMapper);
        this.contract = contractProperties;
        this.backoffice = backofficeProperties;
        this.refresher = domainsRefresher;
    }

    /**
     * Kafka listener for the Backoffice parameter-change event. Records that do
     * not match the contract or the domain key are discarded; a matching one
     * triggers a read of the parameter from Backoffice.
     *
     * @param message the raw Kafka record value, a JSON-encoded envelope
     */
    @KafkaListener(topics = "${users.kafka.topics.administration-events}", groupId = GROUP_ID,
                   properties = "auto.offset.reset=latest")
    public void consume(String message) {
        JsonNode root = readRoot(message);
        if (root == null) {
            return;
        }
        if (!contract.eventType().equals(text(root.get("event_type")))) {
            LOG.info("KAFKA_EVENT_UNKNOWN eventType={}", text(root.get("event_type")));
            return;
        }
        if (!isConfiguredVersion(root)) {
            LOG.warn("KAFKA_EVENT_VERSION_UNSUPPORTED eventVersion={}",
                    root.path("event_version").asText(null));
            return;
        }
        if (!contract.producer().equals(text(root.get("producer")))) {
            LOG.warn("KAFKA_EVENT_PRODUCER_INVALID producer={}", text(root.get("producer")));
            return;
        }

        ParameterChangedPayload payload = readPayload(root.get("payload"));
        if (payload == null) {
            return;
        }
        if (!backoffice.domainKey().equals(payload.paramKey())) {
            LOG.info("KAFKA_EVENT_PARAMETER_NOT_TRACKED paramKey={}", payload.paramKey());
            return;
        }
        refresher.refresh();
    }

    /**
     * Parses the record. A record that is not JSON is discarded: the poison
     * decision for a shared topic cannot be owned twice, and this listener has
     * no side effects to protect, so it simply skips.
     *
     * @param message raw Kafka value
     * @return the parsed JSON, or null when the record is not JSON
     */
    private JsonNode readRoot(String message) {
        try {
            return mapper.readTree(message);
        } catch (Exception exception) {
            LOG.warn("KAFKA_EVENT_NOT_PARSED topic=administration.events reason={}",
                    exception.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * Reads the payload. A malformed payload is discarded: retrying cannot fix
     * it, and the periodic read still converges.
     *
     * @param payload the parsed {@code payload} node
     * @return the typed payload, or null when it cannot be read
     */
    private ParameterChangedPayload readPayload(JsonNode payload) {
        if (payload == null || !payload.isObject()) {
            LOG.warn("KAFKA_EVENT_PAYLOAD_INVALID reason=payload-is-not-an-object");
            return null;
        }
        try {
            return mapper.treeToValue(payload, ParameterChangedPayload.class);
        } catch (JsonProcessingException exception) {
            LOG.warn("KAFKA_EVENT_PAYLOAD_INVALID cause={}", exception.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * @param root parsed event
     * @return whether {@code event_version} is the configured one
     */
    private boolean isConfiguredVersion(JsonNode root) {
        JsonNode version = root.get("event_version");
        return version != null
                && version.isIntegralNumber()
                && version.intValue() == contract.eventVersion();
    }

    /**
     * @param node a JSON field
     * @return its text, or null when the field is missing or not text
     */
    private static String text(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        return node.textValue();
    }
}
