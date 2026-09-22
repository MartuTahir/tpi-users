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

    /**
     * Serializes an event envelope and stores it in the caller's transaction.
     * Subclasses overriding this method must preserve the mandatory transaction
     * and write the event atomically with the associated aggregate change.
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
}
