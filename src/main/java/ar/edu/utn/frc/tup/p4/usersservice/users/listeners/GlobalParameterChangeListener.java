package ar.edu.utn.frc.tup.p4.usersservice.users.listeners;

import ar.edu.utn.frc.tup.p4.usersservice.config.BackofficeClientProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.GlobalParameterContractProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.KafkaEventMapper;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ParameterChangedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsProvider;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Consumes {@code GLOBAL_CONFIGURATION_CHANGED} from Backoffice and refreshes
 * the institutional-domain cache. It is a cache, not a domain write: every
 * non-matching or malformed record is discarded with a log, and the version
 * guard in the provider makes redelivery a no-op. Its own consumer group keeps
 * it from competing with other services reading the same topic.
 */
@SuppressWarnings("PMD.CommentSize") // The cache rationale needs the lines.
@Component
public class GlobalParameterChangeListener {

    /** Logs contract decisions; never the value, the token or an e-mail. */
    private static final Logger LOG = LoggerFactory.getLogger(GlobalParameterChangeListener.class);

    /** Consumer group of this listener, apart from the course listeners. */
    private static final String GROUP_ID = "users-service-parameters";

    /** Deserializes the raw Kafka record in snake_case. */
    private final ObjectMapper mapper;

    /** Expected type, version and producer of the event. */
    private final GlobalParameterContractProperties contract;

    /** Gateway URL, path and, above all, the domain parameter key. */
    private final BackofficeClientProperties backoffice;

    /** Cache the fetched value refreshes. */
    private final InstitutionalDomainsProvider domains;

    /**
     * @param objectMapper deserializes the raw Kafka record
     * @param contractProperties expected event contract
     * @param backofficeProperties holds the domain parameter key
     * @param domainsProvider the cache to refresh
     */
    public GlobalParameterChangeListener(ObjectMapper objectMapper,
                                         GlobalParameterContractProperties contractProperties,
                                         BackofficeClientProperties backofficeProperties,
                                         InstitutionalDomainsProvider domainsProvider) {
        this.mapper = KafkaEventMapper.snakeCase(objectMapper);
        this.contract = contractProperties;
        this.backoffice = backofficeProperties;
        this.domains = domainsProvider;
    }

    /**
     * Kafka listener for the Backoffice parameter-change event. Records that do
     * not match the contract or the domain key are discarded; a matching value
     * with a newer version replaces the cached domains.
     *
     * @param message the raw Kafka record value, a JSON-encoded envelope
     */
    @KafkaListener(topics = "${users.kafka.topics.administration-events}", groupId = GROUP_ID)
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
        if (payload.version() == null) {
            LOG.warn("KAFKA_EVENT_PAYLOAD_INVALID reason=missing-version paramKey={}", payload.paramKey());
            return;
        }
        List<String> nextDomains = readDomains(payload.value());
        if (nextDomains.isEmpty()) {
            LOG.warn("KAFKA_EVENT_PARAMETER_VALUE_EMPTY paramKey={}", payload.paramKey());
            return;
        }
        domains.refresh(nextDomains, payload.version());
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
     * Reads the payload. A malformed payload is discarded: it cannot be
     * applied, and retrying cannot fix it.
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
     * Reads the string array holding the domains. A non-array value is treated
     * as empty, so a malformed value can never clear the cache.
     *
     * @param value the payload value, expected to be an array of strings
     * @return the non-blank domain strings
     */
    private List<String> readDomains(JsonNode value) {
        if (value == null || !value.isArray()) {
            return List.of();
        }
        List<String> collected = new ArrayList<>();
        for (JsonNode node : value) {
            if (node != null && node.isTextual() && !node.asText().isBlank()) {
                collected.add(node.asText());
            }
        }
        return collected;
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
