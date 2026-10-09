package ar.edu.utn.frc.tup.p4.usersservice.shared.notifications;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.EventEnvelope;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.stereotype.Component;

/**
 * Serializes the mail requests that travel on {@code notifications.events}.
 * tpi-notifications reads the topic with Jackson {@code SNAKE_CASE}, so the
 * envelope is written as {@code event_id}, {@code event_type} and
 * {@code payload.correlation_id}. The mapper is dedicated to this topic: a
 * service-wide naming strategy would also rename the Cursos (E2/E3) and
 * audit contracts, whose consumers read camelCase.
 */
@Component
@SuppressWarnings({"PMD.CommentSize", "PMD.AtLeastOneConstructor"})
public class NotificationEventWire {

    /** Serializer of the notifications.events envelope. */
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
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
}
