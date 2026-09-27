package ar.edu.utn.frc.tup.p4.usersservice.shared.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Common Kafka event envelope defined by the platform standard.
 *
 * @param <T>          the payload type
 * @param eventId      the unique event identifier
 * @param eventType    the event type, uppercase words separated by hyphens or
 *                     underscores (one separator per type)
 * @param eventVersion the schema version of the event
 * @param timestamp    when the event was created
 * @param producer     the service that produced the event
 * @param payload      the event payload
 */
@JsonIgnoreProperties(ignoreUnknown = true)
// Comments kept whole: the javadoc here carries either one @param per
// component or the decision record behind the method, and trimming it to six
// lines would drop exactly what stops the next edit from breaking it.
@SuppressWarnings("PMD.CommentSize")
public record EventEnvelope<T>(
        UUID eventId,
        String eventType,
        int eventVersion,
        Instant timestamp,
        String producer,
        T payload) {

    /** Producer identifier of the users service. */
    public static final String PRODUCER = "tema-01-users";

    // Our own events use hyphens, but the envelope also carries other teams'
    // types (tpi-notifications' EMAIL_* templates, tpi-course's
    // STUDENT_ENROLLED), which use underscores. Either separator is valid;
    // mixing both inside one type is not.
    /** Pattern of valid event types: uppercase words, one separator kind. */
    private static final Pattern EVENT_TYPE_PATTERN =
            Pattern.compile("[A-Z0-9]+(?:-[A-Z0-9]+)*|[A-Z0-9]+(?:_[A-Z0-9]+)*");

    /** The minimum supported event schema version. */
    private static final int MIN_EVENT_VERSION = 1;

    /**
     * Validates the invariants of the envelope.
     */
    public EventEnvelope {
        Objects.requireNonNull(eventId, "eventId is required");
        Objects.requireNonNull(eventType, "eventType is required");
        Objects.requireNonNull(timestamp, "timestamp is required");
        Objects.requireNonNull(producer, "producer is required");
        Objects.requireNonNull(payload, "payload is required");
        if (!EVENT_TYPE_PATTERN.matcher(eventType).matches()) {
            throw new IllegalArgumentException(
                    "eventType must use uppercase words separated by hyphens or underscores");
        }
        if (eventVersion < MIN_EVENT_VERSION) {
            throw new IllegalArgumentException("eventVersion must be a positive integer");
        }
        if (producer.isBlank()) {
            throw new IllegalArgumentException("producer is required");
        }
    }

    /**
     * Creates a new envelope with a random id and the current timestamp.
     *
     * @param eventType    the event type
     * @param eventVersion the event schema version
     * @param payload      the event payload
     * @param <T>          the payload type
     * @return the created envelope
     */
    public static <T> EventEnvelope<T> create(String eventType, int eventVersion, T payload) {
        return new EventEnvelope<>(
                UUID.randomUUID(),
                eventType,
                eventVersion,
                Instant.now(),
                PRODUCER,
                payload);
    }
}
