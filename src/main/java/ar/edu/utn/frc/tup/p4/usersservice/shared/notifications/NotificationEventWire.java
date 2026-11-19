package ar.edu.utn.frc.tup.p4.usersservice.shared.notifications;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.EventEnvelope;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.stereotype.Component;

/**
 * Reads and writes the {@code notifications.events} wire. tpi-notifications
 * configures Jackson {@code SNAKE_CASE} for the whole topic, so envelopes and
 * payloads travel as {@code event_id}, {@code event_type},
 * {@code payload.correlation_id} and {@code payload.mail_event_id}. The mapper
 * is dedicated to this topic and independent of the one in
 * {@code KafkaEventMapper}; unknown fields are ignored, so a producer that adds
 * one never breaks this service (DEC-34).
 */
@Component
@SuppressWarnings({"PMD.CommentSize", "PMD.AtLeastOneConstructor"})
public class NotificationEventWire {

    /** Serializer and reader of the notifications.events wire. */
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    /**
     * @param envelope mail-request envelope to serialize
     * @return the JSON string stored in the outbox and published to the topic
     * @throws IllegalStateException if the envelope cannot be serialized
     */
    public String serialize(EventEnvelope<?> envelope) {
        try {
            return MAPPER.writeValueAsString(envelope);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize event " + envelope.eventType(), exception);
        }
    }

    /**
     * Parses a raw record of the topic. A record that is not JSON cannot be
     * attributed to any contract, so it is reported as absent instead of
     * throwing.
     *
     * @param message raw Kafka value
     * @return the parsed tree, or null when the record is not JSON
     */
    public JsonNode readTree(String message) {
        try {
            return MAPPER.readTree(message);
        } catch (JsonProcessingException exception) {
            return null;
        }
    }

    /**
     * Binds a {@code payload} node to its contract type.
     *
     * @param payload parsed {@code payload} node
     * @param type contract type to bind
     * @param <T> contract type
     * @return the bound payload
     * @throws JsonProcessingException when the node does not match the contract
     */
    public <T> T readPayload(JsonNode payload, Class<T> type) throws JsonProcessingException {
        return MAPPER.treeToValue(payload, type);
    }
}
