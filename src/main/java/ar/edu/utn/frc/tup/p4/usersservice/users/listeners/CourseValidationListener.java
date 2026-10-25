package ar.edu.utn.frc.tup.p4.usersservice.users.listeners;

import ar.edu.utn.frc.tup.p4.usersservice.config.CourseValidationContractProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ProcessedEventRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.EventEnvelope;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.KafkaEventMapper;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserUpsertedPublisher;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;

import java.util.Map;
import java.util.UUID;

/** Consumes course-validation events and activates STUDENT accounts. */
@Component
public class CourseValidationListener {

    /** Logs malformed, duplicate, unrecognized, or unsupported events. */
    private static final Logger LOG = LoggerFactory.getLogger(CourseValidationListener.class);

    /** Envelope field that identifies the event. */
    private static final String EVENT_ID = "event_id";

    /** Envelope field that names the event type. */
    private static final String EVENT_TYPE = "event_type";

    /** Deserializes the raw Kafka message into an {@link EventEnvelope}. */
    private final ObjectMapper mapper;
    /** Repository used to activate the account once validated. */
    private final UserRepository repo;
    /** Idempotency guard: records each event id already processed (DEC-13). */
    private final ProcessedEventRepository processedEvents;
    /** Publishes the outgoing notification once the account is activated. */
    private final NotificationEventPublisher mails;
    /** Expected type, version, producer, results and payload fields. */
    private final CourseValidationContractProperties contract;
    /** Publishes the directory copy once ACTIVE. */
    private final UserUpsertedPublisher userUpserted;

    /**
     * @param objectMapper deserializes the raw Kafka message
     * @param userRepository used to activate the account once validated
     * @param processedEventRepository idempotency guard (DEC-13)
     * @param notificationPublisher publishes the outgoing notification
     * @param contractProperties expected event contract
     * @param userUpsertedPublisher publishes the directory copy once ACTIVE
     */
    // One @param per dependency exceeds PMD's 6-line CommentSize cap.
    @SuppressWarnings("PMD.CommentSize")
    public CourseValidationListener(ObjectMapper objectMapper, UserRepository userRepository,
                                   ProcessedEventRepository processedEventRepository,
                                   NotificationEventPublisher notificationPublisher,
                                   CourseValidationContractProperties contractProperties,
                                   UserUpsertedPublisher userUpsertedPublisher) {
        this.mapper = KafkaEventMapper.snakeCase(objectMapper); this.repo = userRepository;
        this.processedEvents = processedEventRepository; this.mails = notificationPublisher;
        this.contract = contractProperties; this.userUpserted = userUpsertedPublisher;
    }

    /**
     * Kafka listener for course-validation results. Validates the envelope's
     * type/version/producer against the configured contract, guards against
     * duplicate delivery (DEC-13), and activates the account.
     * @param record the Kafka record with its event value and trace headers
     */
    @KafkaListener(topics = "${users.kafka.topics.courses-events}")
    @Transactional
    public void consumeRecord(ConsumerRecord<String, String> record) {
        try (ar.edu.utn.frc.tup.p4.usersservice.shared.events.MDCTraceContext.Scope ignored =
                     ar.edu.utn.frc.tup.p4.usersservice.shared.events.MDCTraceContext.open(
                             header(record, "traceparent"), header(record, "X-Request-Id"))) {
            consume(record.value());
        }
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), java.nio.charset.StandardCharsets.UTF_8);
    }

    /** Direct listener entry for tests that do not create a Kafka record.
     * @param message raw serialized event
     */
    @Transactional
    public void consume(String message) {
        consumeMessage(message);
    }

    private void consumeMessage(String message) {
        JsonNode root = readRoot(message);
        if (root == null) {
            throw new CourseEventPoisonException("Course validation event is empty");
        }
        if (!contract.eventType().equals(text(root.get(EVENT_TYPE)))) {
            LOG.info(
                    "KAFKA_EVENT_UNKNOWN eventId={} eventType={}",
                    text(root.get(EVENT_ID)),
                    text(root.get(EVENT_TYPE)));
            return;
        }
        if (!isConfiguredVersion(root)) {
            LOG.warn(
                    "KAFKA_EVENT_VERSION_UNSUPPORTED eventId={} eventType={} eventVersion={}",
                    text(root.get(EVENT_ID)),
                    text(root.get(EVENT_TYPE)),
                    root.path("event_version").asText(null));
            return;
        }
        if (!contract.producer().equals(text(root.get("producer")))) {
            LOG.error(
                    "KAFKA_EVENT_PRODUCER_INVALID eventId={} eventType={} producer={}",
                    text(root.get(EVENT_ID)),
                    text(root.get(EVENT_TYPE)),
                    text(root.get("producer")));
            throw new CourseEventPoisonException(
                    "Course validation producer does not match the contract");
        }

        var fields = contract.payload();
        JsonNode payload = root.get("payload");
        if (payload == null
                || !payload.isObject()
                || !payload.path(fields.userId()).isTextual()
                || !payload.path(fields.result()).isTextual()
                || !payload.path(fields.courseId()).isTextual()) {
            LOG.error(
                    "KAFKA_EVENT_PAYLOAD_INVALID eventId={} eventType={} eventVersion={}",
                    text(root.get(EVENT_ID)),
                    text(root.get(EVENT_TYPE)),
                    root.path("event_version").asText(null));
            throw new CourseEventPoisonException("Course validation payload is invalid");
        }

        UUID userId;
        try {
            userId = UUID.fromString(payload.path(fields.userId()).textValue());
        } catch (IllegalArgumentException exception) {
            LOG.error(
                    "KAFKA_EVENT_PAYLOAD_INVALID eventId={} field={}",
                    text(root.get(EVENT_ID)),
                    fields.userId());
            throw new CourseEventPoisonException(
                    "Course validation userId is not a UUID", exception);
        }

        EventEnvelope<JsonNode> envelope = readEnvelope(root);
        if (envelope == null) {
            return;
        }

        User user = repo.findByIdAndDeletedAtIsNull(userId)
                .orElseThrow(() -> new IllegalStateException(
                        "Course validation user does not exist: " + userId));
        UUID envelopeOrganizationId = parseOrganizationId(root.get("organization_id"));
        if (envelopeOrganizationId == null) {
            throw new CourseEventPoisonException("Course validation organization_id is required");
        }
        if (!envelopeOrganizationId.equals(user.getOrganizationId())) {
            throw new CourseEventPoisonException("Course validation organization does not match the account");
        }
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
        if (!contract.enablingResults().contains(result)) {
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
        userUpserted.publish(user);
        mails.send(EmailType.WHITELISTING_RESOLVED, user.getId(), user.getEmail(),
                Map.of("firstNames", user.getFirstNames()));
    }

    private UUID parseOrganizationId(JsonNode value) {
        if (value == null || !value.isTextual()) {
            return null;
        }
        try {
            return UUID.fromString(value.textValue());
        } catch (IllegalArgumentException exception) {
            throw new CourseEventPoisonException("Course validation organization_id is invalid", exception);
        }
    }

    /**
     * Parses the record. Invalid JSON is poison and is not retried.
     * @param message raw Kafka value
     * @return the parsed JSON
     */
    private JsonNode readRoot(String message) {
        try {
            return mapper.readTree(message);
        } catch (Exception exception) {
            LOG.error("KAFKA_EVENT_INVALID topic=courses.events", exception);
            throw new CourseEventPoisonException(
                    "Course validation event is not valid JSON", exception);
        }
    }

    /**
     * @param root parsed event
     * @return whether {@code eventVersion} is the configured one
     */
    private boolean isConfiguredVersion(JsonNode root) {
        JsonNode version = root.get("event_version");
        return version != null
                && version.isIntegralNumber()
                && version.intValue() == contract.eventVersion();
    }

    /**
     * Builds the envelope after the poison checks. Any other envelope problem
     * is discarded, matching the platform contract.
     * @param root parsed event whose type and version already matched
     * @return the envelope, or null when it must be discarded
     */
    private EventEnvelope<JsonNode> readEnvelope(JsonNode root) {
        try {
            return mapper.convertValue(root, new TypeReference<>() { });
        } catch (Exception exception) {
            LOG.error("KAFKA_EVENT_INVALID topic=courses.events", exception);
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
