package ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Transactional outbox row persisted with its business change.
 */
@Entity
@Table(name = "outbox_events")
@SuppressWarnings("PMD.CommentSize")
public class OutboxEvent {

    /** Minimum allowed retry attempts threshold. */
    private static final int MIN_ALLOWED_ATTEMPTS = 1;

    /** Unique identifier of the outbox record. */
    @Id
    @Column(name = "outbox_id", columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID outboxId;

    /** Unique identifier of the domain event. */
    @Column(name = "event_id", nullable = false, unique = true, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID eventId;

    /** Type name of the domain event. */
    @Column(name = "event_type", nullable = false)
    private String eventType;

    /** Aggregate root type associated with the event. */
    @Column(name = "aggregate_type", nullable = false)
    private String aggregateType;

    /** Identifier of the aggregate root. */
    @Column(name = "aggregate_id", nullable = false, columnDefinition = "CHAR(36)")
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID aggregateId;

    /** Destination Kafka topic where the event is published. */
    @Column(name = "destination_topic", nullable = false)
    private String destinationTopic;

    /** Partitioning message key for the Kafka record. */
    @Column(name = "message_key", nullable = false)
    private String messageKey;

    /** Serialized JSON payload of the event. */
    @Column(nullable = false, columnDefinition = "JSON")
    private String payload;

    /** Current publication status of the outbox event. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OutboxStatus status;

    /** Number of publication attempts recorded so far. */
    @Column(nullable = false)
    private int attempts;

    /** Earliest instant a later poll may claim this still-pending row. */
    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;

    /** Timestamp when the outbox record was created. */
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** Timestamp when the event was successfully published. */
    @Column(name = "published_at")
    private Instant publishedAt;

    /**
     * JPA default constructor.
     */
    protected OutboxEvent() {
        // JPA required empty constructor.
    }

    /**
     * Factory method to create a new pending outbox event.
     *
     * @param eventId unique event identifier
     * @param eventType type of event being published
     * @param aggregateType aggregate root type
     * @param aggregateId aggregate root identifier
     * @param destinationTopic target message topic
     * @param messageKey key for message ordering
     * @param payload event payload as JSON string
     * @return new pending outbox event instance
     */
    public static OutboxEvent pending(
            UUID eventId,
            String eventType,
            String aggregateType,
            UUID aggregateId,
            String destinationTopic,
            String messageKey,
            String payload) {
        Objects.requireNonNull(eventId, "eventId is required");
        Objects.requireNonNull(aggregateId, "aggregateId is required");
        requireNonBlank(eventType, "eventType");
        requireNonBlank(aggregateType, "aggregateType");
        requireNonBlank(destinationTopic, "destinationTopic");
        requireNonBlank(messageKey, "messageKey");
        requireNonBlank(payload, "payload");

        OutboxEvent event = new OutboxEvent();
        event.outboxId = UUID.randomUUID();
        event.eventId = eventId;
        event.eventType = eventType;
        event.aggregateType = aggregateType;
        event.aggregateId = aggregateId;
        event.destinationTopic = destinationTopic;
        event.messageKey = messageKey;
        event.payload = payload;
        event.status = OutboxStatus.PENDING;
        event.attempts = 0;
        event.createdAt = Instant.now();
        return event;
    }

    /**
     * Marks the event as successfully published.
     * Subclasses that override must still update status and published timestamps.
     */
    public void markPublished() {
        this.status = OutboxStatus.PUBLISHED;
        this.publishedAt = Instant.now();
    }

    /**
     * Records a failed attempt, updating to FAILED if threshold reached.
     * Subclasses overriding this must increment attempts and check limit.
     *
     * @param maxAttempts maximum retry attempts before marking as failed
     */
    public void recordFailedAttempt(int maxAttempts) {
        if (maxAttempts < MIN_ALLOWED_ATTEMPTS) {
            throw new IllegalArgumentException("maxAttempts must be a positive integer");
        }
        this.attempts++;
        if (attempts >= maxAttempts) {
            this.status = OutboxStatus.FAILED;
        }
    }

    /**
     * Leaves the row pending until the given instant.
     *
     * @param earliest earliest instant another poll may claim this row
     */
    public void deferUntil(Instant earliest) {
        this.nextAttemptAt = Objects.requireNonNull(earliest, "nextAttemptAt is required");
    }

    private static void requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
    }

    /**
     * Returns the unique outbox record identifier.
     *
     * @return the outbox id
     */
    public UUID getOutboxId() {
        return outboxId;
    }

    /**
     * Returns the unique event identifier.
     *
     * @return the event id
     */
    public UUID getEventId() {
        return eventId;
    }

    /**
     * Returns the type name of the domain event.
     *
     * @return the event type
     */
    public String getEventType() {
        return eventType;
    }

    /**
     * Returns the aggregate root type.
     *
     * @return the aggregate type
     */
    public String getAggregateType() {
        return aggregateType;
    }

    /**
     * Returns the aggregate root identifier.
     *
     * @return the aggregate id
     */
    public UUID getAggregateId() {
        return aggregateId;
    }

    /**
     * Returns the destination message topic.
     *
     * @return the destination topic
     */
    public String getDestinationTopic() {
        return destinationTopic;
    }

    /**
     * Returns the message key for partitioning.
     *
     * @return the message key
     */
    public String getMessageKey() {
        return messageKey;
    }

    /**
     * Returns the serialized JSON event payload.
     *
     * @return the payload
     */
    public String getPayload() {
        return payload;
    }

    /**
     * Returns the current publication status.
     *
     * @return the outbox status
     */
    public OutboxStatus getStatus() {
        return status;
    }

    /**
     * Returns the creation timestamp.
     *
     * @return the creation timestamp
     */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /**
     * Returns the publication timestamp, if published.
     *
     * @return the publication timestamp
     */
    public Instant getPublishedAt() {
        return publishedAt;
    }

    /**
     * Returns the number of publication attempts.
     *
     * @return the number of attempts
     */
    public int getAttempts() {
        return attempts;
    }

    /**
     * Returns the earliest instant another poll may claim this row.
     *
     * @return the next attempt instant, or null when the row is due now
     */
    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }
}
