package ar.edu.utn.frc.tup.p4.usersservice.users.listeners;

import ar.edu.utn.frc.tup.p4.usersservice.config.CourseValidationContractProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ProcessedEventRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.EventEnvelope;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Consumes course-validation events and activates STUDENT accounts. */
@Component
public class CourseValidationListener {

    /** Logs malformed, duplicate, unrecognized, or unsupported events. */
    private static final Logger LOG = LoggerFactory.getLogger(CourseValidationListener.class);

    /** SPEC §13.4: the only two results Cursos sends that enable the account. */
    private static final Set<String> ENABLING_RESULTS = Set.of("VALIDADO_PADRON", "VALIDADO_EXCEPCION");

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
     * @param contractProperties expected event contract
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
    @KafkaListener(topics = "${users.kafka.topics.courses-events}")
    @Transactional
    public void consume(String message) {
        EventEnvelope<JsonNode> envelope;
        try {
            envelope = mapper.readValue(
                    message,
                    new TypeReference<>() {
                    });
        } catch (Exception exception) {
            LOG.error("KAFKA_EVENT_INVALID topic=courses.events", exception);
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

        User user = repo.findByIdAndDeletedAtIsNull(userId)
                .orElseThrow(() -> new IllegalStateException(
                        "Course validation user does not exist: " + userId));
        // DEC-13: claim returns whether the id was inserted. A duplicate does
        // not throw, so this transaction is not left rollback-only. The user
        // is loaded first: a missing account is not marked as processed.
        if (!processedEvents.claim(envelope.eventId().toString(), envelope.eventType())) {
            LOG.debug("KAFKA_EVENT_DUPLICATE eventId={}", envelope.eventId());
            return;
        }

        // DEC-09: result and courseId are used and then discarded.
        // Courses owns that data; duplicating it would be a second source of
        // truth for the same fact.
        String result = payload.path(fields.result()).textValue();
        if (!ENABLING_RESULTS.contains(result)) {
            LOG.info("KAFKA_EVENT_RESULT_NOT_ENABLING eventId={} result={}", envelope.eventId(), result);
            return;
        }

        // Courses republishes on redelivery with a fresh eventId, so the claim
        // above does not catch those copies: only the transition decides the mail.
        if (!user.activateAfterCourseValidation()) {
            LOG.debug("KAFKA_EVENT_ALREADY_ACTIVE eventId={}", envelope.eventId());
            return;
        }
        repo.save(user);
        mails.send(EmailType.WHITELISTING_RESOLVED, user.getId(), user.getEmail(),
                Map.of("firstNames", user.getFirstNames()));
    }
}
