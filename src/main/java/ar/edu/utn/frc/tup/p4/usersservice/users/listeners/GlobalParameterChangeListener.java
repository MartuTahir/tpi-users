package ar.edu.utn.frc.tup.p4.usersservice.users.listeners;

import ar.edu.utn.frc.tup.p4.usersservice.config.BackofficeClientProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.GlobalParameterContractProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.TrustedDeviceProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.KafkaEventMapper;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.DynamicParameters;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsRefresher;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Consumes {@code GLOBAL_CONFIGURATION_CHANGED} from Backoffice as an
 * invalidation hint only. The broker does not authenticate producers, so
 * nothing in the event is trusted beyond {@code event_type} and
 * {@code payload.param_key}: a matching event asks the refresher for an
 * authenticated Backoffice read, which is throttled and never blocks this
 * thread. Each instance joins its own consumer group so every replica gets
 * the hint, starting from the latest offset because the startup read already
 * covers what happened before.
 */
@SuppressWarnings("PMD.CommentSize") // The trust boundary needs the lines.
@Component
@ConditionalOnProperty(name = "users.admin-emergency-recovery.run", havingValue = "false", matchIfMissing = true)
public class GlobalParameterChangeListener {

    /** Logs contract decisions; never the value, the token or an e-mail. */
    private static final Logger LOG = LoggerFactory.getLogger(GlobalParameterChangeListener.class);

    /** Event Backoffice publishes when an ADMIN creates a parameter from the catalog. */
    private static final String DEFINITION_CREATED = "PARAMETER_DEFINITION_CREATED";

    /** Consumer group of this instance, from configuration. */
    static final String GROUP_ID = "${users.kafka.global-parameters.group-id}";

    /** Deserializes the raw Kafka record in snake_case. */
    private final ObjectMapper mapper;

    /** Expected type of the event. */
    private final GlobalParameterContractProperties contract;

    /** Holds the domain parameter key. */
    private final BackofficeClientProperties backoffice;

    /** DEC-56: holds the trusted-device limit key, the second one tracked. */
    private final TrustedDeviceProperties devices;

    /** The t01.* keys Backoffice can change, the third kind tracked. */
    private final DynamicParameters dynamic;

    /** Reads the parameter from Backoffice and reconciles the cache. */
    private final InstitutionalDomainsRefresher refresher;

    /**
     * @param objectMapper deserializes the raw Kafka record
     * @param contractProperties expected event contract
     * @param backofficeProperties holds the domain parameter key
     * @param deviceProperties holds the trusted-device limit key
     * @param dynamicParameters knows the t01.* keys
     * @param domainsRefresher reads the parameters and reconciles the caches
     */
    public GlobalParameterChangeListener(ObjectMapper objectMapper,
                                         GlobalParameterContractProperties contractProperties,
                                         BackofficeClientProperties backofficeProperties,
                                         TrustedDeviceProperties deviceProperties,
                                         DynamicParameters dynamicParameters,
                                         InstitutionalDomainsRefresher domainsRefresher) {
        this.mapper = KafkaEventMapper.snakeCase(objectMapper);
        this.contract = contractProperties;
        this.backoffice = backofficeProperties;
        this.devices = deviceProperties;
        this.dynamic = dynamicParameters;
        this.refresher = domainsRefresher;
    }

    /**
     * Kafka listener for the Backoffice parameter-change event. A record of
     * another type or for another key is discarded; a matching one asks for a
     * read of the parameter from Backoffice.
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
        String eventType = text(root.get("event_type"));
        if (!contract.eventType().equals(eventType) && !DEFINITION_CREATED.equals(eventType)) {
            LOG.info("KAFKA_EVENT_UNKNOWN eventType={}", eventType);
            return;
        }
        String paramKey = text(root.path("payload").get("param_key"));
        if (!isTracked(eventType, paramKey)) {
            LOG.info("KAFKA_EVENT_PARAMETER_NOT_TRACKED paramKey={}", paramKey);
            return;
        }
        refresher.requestRead();
    }

    /**
     * A change can be for any tracked key. A definition created from the catalog can only
     * be for a t01.* key: the domains and the device limit already exist in Backoffice.
     *
     * @param eventType the type of an event this listener handles
     * @param paramKey the key the event is about
     * @return whether the event asks for a read
     */
    private boolean isTracked(String eventType, String paramKey) {
        if (DEFINITION_CREATED.equals(eventType)) {
            return dynamic.tracks(paramKey);
        }
        return backoffice.domainKey().equals(paramKey) || isDeviceLimitKey(paramKey) || dynamic.tracks(paramKey);
    }

    private boolean isDeviceLimitKey(String paramKey) {
        String key = devices.backofficeKey();
        return key != null && !key.isBlank() && key.equals(paramKey);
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
