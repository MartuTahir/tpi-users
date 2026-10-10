package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Writes standard Kafka events to the transactional outbox.
 */
@Component
@SuppressWarnings("PMD.CommentSize")
public class AccountEventPublisher {

    /** Persists events in the transactional outbox. */
    private final OutboxRepository outbox;
    /** Serializes event envelopes for broker delivery. */
    private final ObjectMapper mapper;

    /**
     * Creates a publisher backed by the outbox repository.
     *
     * @param outboxRepository transactional outbox repository
     * @param objectMapper event-envelope serializer
     */
    public AccountEventPublisher(OutboxRepository outboxRepository, ObjectMapper objectMapper) {
        this.outbox = outboxRepository;
        this.mapper = objectMapper;
    }

    // Subclasses overriding this method must preserve the mandatory transaction
    // and write the event atomically with the associated aggregate change.
    /**
     * Serializes an event envelope and stores it in the caller's transaction.
     *
     * @param topic destination Kafka topic
     * @param messageKey broker partitioning key
     * @param eventType event contract name
     * @param eventVersion event contract version
     * @param aggregateType aggregate category associated with the event
     * @param aggregateId aggregate identifier associated with the event
     * @param payload event-specific payload
     * @throws IllegalStateException if the envelope cannot be serialized
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void publish(
            String topic,
            String messageKey,
            String eventType,
            int eventVersion,
            String aggregateType,
            UUID aggregateId,
            Object payload) {
        EventEnvelope<Object> envelope =
                EventEnvelope.create(eventType, eventVersion, payload);
        try {
            outbox.save(OutboxEvent.pending(
                    envelope.eventId(),
                    envelope.eventType(),
                    aggregateType,
                    aggregateId,
                    topic,
                    messageKey,
                    mapper.writeValueAsString(envelope)));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize event " + eventType, exception);
        }
    }

    /**
     * Stores an already serialized envelope in the caller's transaction. Events
     * whose consumer pins a different wire format serialize with their own
     * strategy and hand the JSON in here; {@code notifications.events} is the
     * case: tpi-notifications reads it with Jackson {@code SNAKE_CASE}, while
     * the Cursos and audit contracts stay camelCase.
     *
     * @param topic destination Kafka topic
     * @param messageKey broker partitioning key
     * @param envelope event envelope with its identity and payload
     * @param aggregateType aggregate category associated with the event
     * @param aggregateId aggregate identifier associated with the event
     * @param serializedEnvelope JSON already serialized in that event's wire format
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void publishSerialized(
            String topic,
            String messageKey,
            EventEnvelope<?> envelope,
            String aggregateType,
            UUID aggregateId,
            String serializedEnvelope) {
        outbox.save(OutboxEvent.pending(
                envelope.eventId(),
                envelope.eventType(),
                aggregateType,
                aggregateId,
                topic,
                messageKey,
                serializedEnvelope));
    }
}
