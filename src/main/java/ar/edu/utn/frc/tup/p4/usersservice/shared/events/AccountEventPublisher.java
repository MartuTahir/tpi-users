package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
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
    /** Reads the organization scope from persisted user aggregates. */
    private final UserRepository users;

    /**
     * Creates a publisher backed by the outbox repository.
     *
     * @param outboxRepository transactional outbox repository
     * @param objectMapper event-envelope serializer
     * @param userRepository repository used to read the persisted source account
     */
    public AccountEventPublisher(
            OutboxRepository outboxRepository, ObjectMapper objectMapper, UserRepository userRepository) {
        this.outbox = outboxRepository;
        this.mapper = KafkaEventMapper.snakeCase(objectMapper);
        this.users = userRepository;
    }

    /**
     * Reads an account's organization from its persisted source row.
     *
     * @param userId user aggregate identifier
     * @return the source row's organization, or null for a platform account
     */
    public UUID userOrganization(UUID userId) {
        User source = users.findById(userId)
                .orElseThrow(() -> new IllegalStateException("Event source user row is missing"));
        return source.getOrganizationId();
    }

    /** Builds an audit source for an account attempt, including unknown account identifiers.
     * @param userId attempted account identifier
     * @return user event source; an absent row has no organization scope
     */
    public EventSource userAuditSource(UUID userId) {
        UUID organizationId = users.findById(userId).map(User::getOrganizationId).orElse(null);
        return new EventSource("user", userId, organizationId);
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
        if (!"user".equals(aggregateType) && !"session".equals(aggregateType)) {
            throw new IllegalArgumentException("An organization scope is required for this event aggregate");
        }
        UUID organizationId = userOrganization(aggregateId);
        publish(topic, messageKey, eventType, eventVersion,
                new EventSource(aggregateType, aggregateId, organizationId), payload);
    }

    /**
     * Serializes an event envelope with organization scope resolved from its source.
     *
     * @param topic destination Kafka topic
     * @param messageKey broker partitioning key
     * @param eventType event contract name
     * @param eventVersion event contract version
     * @param source persisted aggregate and organization, or a trusted configured origin for external aggregates
     * @param payload event-specific payload
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void publish(
            String topic,
            String messageKey,
            String eventType,
            int eventVersion,
            EventSource source,
            Object payload) {
        Objects.requireNonNull(source, "Event source is required");
        try (MDCTraceContext.Scope ignored = MDCTraceContext.open(
                MDCTraceContext.traceparent(), MDCTraceContext.requestId())) {
            EventEnvelope<Object> envelope =
                    EventEnvelope.create(eventType, eventVersion, source.organizationId(), payload);
            outbox.save(OutboxEvent.pending(
                    envelope.eventId(),
                    envelope.eventType(),
                    source.aggregateType(),
                    source.aggregateId(),
                    topic,
                    messageKey,
                    mapper.writeValueAsString(envelope))
                    .withCorrelation(MDCTraceContext.traceparent(), MDCTraceContext.requestId()));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize event " + eventType, exception);
        }
    }

    /**
     * Stores an already serialized envelope in the caller's transaction. Events
     * that need a dedicated serializer hand the JSON in here;
     * {@code notifications.events} is the case, written by
     * {@code NotificationEventWire}. Every Kafka contract of this service is
     * snake_case on the wire.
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
        try (MDCTraceContext.Scope ignored = MDCTraceContext.open(
                MDCTraceContext.traceparent(), MDCTraceContext.requestId())) {
            outbox.save(OutboxEvent.pending(
                    envelope.eventId(),
                    envelope.eventType(),
                    aggregateType,
                    aggregateId,
                    topic,
                    messageKey,
                    serializedEnvelope)
                    .withCorrelation(MDCTraceContext.traceparent(), MDCTraceContext.requestId()));
        }
    }

    /** Identifies a persisted non-user aggregate and its owning organization.
     *
     * @param aggregateType persisted aggregate category
     * @param aggregateId persisted aggregate identifier
     * @param organizationId organization from the persisted source row or trusted configured origin; null for platform
     */
    // The source identity needs documentation for all three record components.
    @SuppressWarnings("PMD.CommentSize")
    public record EventSource(String aggregateType, UUID aggregateId, UUID organizationId) {
        /**
         * Validates the source identity while allowing platform sources to omit organization.
         *
         * @param aggregateType persisted aggregate category
         * @param aggregateId persisted aggregate identifier
         * @param organizationId organization from a persisted row or trusted configured origin; null for platform rows
         */
        public EventSource {
            Objects.requireNonNull(aggregateType, "Aggregate type is required");
            Objects.requireNonNull(aggregateId, "Aggregate identifier is required");
        }
    }
}
