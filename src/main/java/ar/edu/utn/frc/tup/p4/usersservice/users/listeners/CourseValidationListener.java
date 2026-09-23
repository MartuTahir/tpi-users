package ar.edu.utn.frc.tup.p4.usersservice.users.listeners;

import ar.edu.utn.frc.tup.p4.usersservice.config.CourseValidationContractProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ProcessedEventRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.EventEnvelope;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.ProcessedEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

/** Consumes course-validation events and activates STUDENT accounts. */
@Component
public class CourseValidationListener {

    /** Logs malformed, duplicate, unrecognized, or unsupported events. */
    private static final Logger LOG = LoggerFactory.getLogger(CourseValidationListener.class);

    /** Deserializes the raw Kafka message into an {@link EventEnvelope}. */
    private final ObjectMapper mapper;
    /** Repository used to activate the account once validated. */
    private final UserRepository repo;
    /** Idempotency guard: records each event id already processed (DEC-13). */
    private final ProcessedEventRepository processedEvents;
    /** Publishes the outgoing notification once the account is activated. */
    private final NotificationEventPublisher mails;
    /** Expected event type, version, producer, and payload field names. */
    private final CourseValidationContractProperties contract;

    /**
     * @param objectMapper deserializes the raw Kafka message
     * @param userRepository used to activate the account once validated
     * @param processedEventRepository idempotency guard (DEC-13)
     * @param notificationPublisher publishes the outgoing notification
     * @param contractProperties expected event type, version, producer, and
     *                            payload field names
     */
    public CourseValidationListener(ObjectMapper objectMapper, UserRepository userRepository,
                                   ProcessedEventRepository processedEventRepository,
                                   NotificationEventPublisher notificationPublisher,
                                   CourseValidationContractProperties contractProperties) {
        this.mapper = objectMapper; this.repo = userRepository;
        this.processedEvents = processedEventRepository; this.mails = notificationPublisher;
        this.contract = contractProperties;
    }

    /**
     * Kafka listener for course-validation results. Validates the envelope's
     * type/version/producer against the configured contract, guards against
     * duplicate delivery (DEC-13), and activates the account.
     * @param message the raw Kafka record value, a JSON-encoded EventEnvelope
     */
    @KafkaListener(topics = "${users.kafka.topics.course-events}")
    @Transactional
    public void consume(String message) {
        EventEnvelope<JsonNode> envelope;
        try {
            envelope = mapper.readValue(
                    message,
                    new TypeReference<>() {
                    });
        } catch (Exception exception) {
            LOG.error("KAFKA_EVENT_INVALID topic=course-events", exception);
            return;
        }

        if (!contract.eventType().equals(envelope.eventType())) {
            LOG.info(
                    "KAFKA_EVENT_UNKNOWN eventId={} eventType={}",
                    envelope.eventId(),
                    envelope.eventType());
            return;
        }
        if (envelope.eventVersion() != contract.eventVersion()) {
            LOG.warn(
                    "KAFKA_EVENT_VERSION_UNSUPPORTED eventId={} eventType={} eventVersion={}",
                    envelope.eventId(),
                    envelope.eventType(),
                    envelope.eventVersion());
            return;
        }
        if (!contract.producer().equals(envelope.producer())) {
            LOG.error(
                    "KAFKA_EVENT_PRODUCER_INVALID eventId={} eventType={} producer={}",
                    envelope.eventId(),
                    envelope.eventType(),
                    envelope.producer());
            return;
        }

        var fields = contract.payload();
        JsonNode payload = envelope.payload();
        if (!payload.isObject()
                || !payload.path(fields.userId()).isTextual()
                || !payload.path(fields.result()).isTextual()
                || !payload.path(fields.courseId()).isTextual()) {
            LOG.error(
                    "KAFKA_EVENT_PAYLOAD_INVALID eventId={} eventType={} eventVersion={}",
                    envelope.eventId(),
                    envelope.eventType(),
                    envelope.eventVersion());
            return;
        }

        UUID userId;
        try {
            userId = UUID.fromString(payload.path(fields.userId()).textValue());
        } catch (IllegalArgumentException exception) {
            LOG.error(
                    "KAFKA_EVENT_PAYLOAD_INVALID eventId={} field={}",
                    envelope.eventId(),
                    fields.userId());
            return;
        }

        // DEC-13 - idempotency: INSERT and catch the duplicate. NOT a prior
        // SELECT: under REPEATABLE READ (DEC-20 r5), two concurrent consumers
        // with the same eventId can BOTH see the row missing.
        try {
            processedEvents.saveAndFlush(
                    new ProcessedEvent(envelope.eventId().toString(), envelope.eventType()));
        } catch (DataIntegrityViolationException alreadyProcessed) {
            LOG.debug("KAFKA_EVENT_DUPLICATE eventId={}", envelope.eventId());
            return;
        }

        // DEC-09: result and courseId are used and then discarded.
        // Courses owns that data; duplicating it would be a second source of
        // truth for the same fact.
        repo.findByIdAndDeletedAtIsNull(userId).ifPresent(u -> {
            u.activateAfterCourseValidation();   // No-op if already ACTIVE.
            repo.save(u);
            mails.send(EmailType.WHITELISTING_RESOLVED, u.getId(), u.getEmail(),
                    Map.of("firstNames", u.getFirstNames()));
        });
    }
}
