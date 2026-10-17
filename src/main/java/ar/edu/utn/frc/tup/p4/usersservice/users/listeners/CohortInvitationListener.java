package ar.edu.utn.frc.tup.p4.usersservice.users.listeners;

import ar.edu.utn.frc.tup.p4.usersservice.config.InvitationContractProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.InvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.CohortInvitationsRequestedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.CohortInvitationsRequestedPayload.InvitationEntryPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.KafkaEventMapper;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.InvitationBatchService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Consumes {@code COHORT_INVITATIONS_REQUESTED} (E1) from Cursos. Validates
 * type, version and producer against the configured contract, dead-letters
 * events of its own type with an invalid producer or payload and delegates to
 * {@link InvitationBatchService}, which writes E2, the E4 mails and the audit
 * trail in one transaction. Its own consumer group keeps it from competing
 * with {@link CourseValidationListener} for the partitions of
 * {@code courses.events}: two listeners sharing a group would be competing
 * consumers of each other's records, and each group must own the poison
 * decision for its own contract so a record never lands twice in the DLT.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass"}) // Contract validation and DLT routing share this consumer boundary.
@Component
public class CohortInvitationListener {

    /** Logs contract decisions; never a token, a link or an e-mail (rule 7). */
    private static final Logger LOG = LoggerFactory.getLogger(CohortInvitationListener.class);

    /** Consumer group of the invitation listener, apart from course validation. */
    private static final String GROUP_ID = "users-service-invitations";

    /** Envelope field holding the event id. */
    private static final String EVENT_ID = "event_id";

    /** Envelope field holding the event type. */
    private static final String EVENT_TYPE = "event_type";

    /** Envelope field holding the contract version. */
    private static final String EVENT_VERSION = "event_version";

    /** Envelope field holding the producer name. */
    private static final String PRODUCER = "producer";

    /** Envelope field holding the payload object. */
    private static final String PAYLOAD = "payload";

    /** Deserializes the raw Kafka record. */
    private final ObjectMapper mapper;

    /** Expected type, version and producer of E1. */
    private final InvitationContractProperties contract;

    /** Applies the batch: classification, tokens, E2/E4 and audit. */
    private final InvitationBatchService batches;

    /** Invitation limits: the per-event entries ceiling. */
    private final InvitationProperties properties;

    /**
     * @param objectMapper deserializes the raw Kafka record
     * @param contractProperties expected event contract
     * @param invitationBatchService applies the batch in one transaction
     * @param invitationProperties invitation limits, such as the entries ceiling
     */
    public CohortInvitationListener(ObjectMapper objectMapper,
                                    InvitationContractProperties contractProperties,
                                    InvitationBatchService invitationBatchService,
                                    InvitationProperties invitationProperties) {
        this.mapper = KafkaEventMapper.snakeCase(objectMapper);
        this.contract = contractProperties;
        this.batches = invitationBatchService;
        this.properties = invitationProperties;
    }

    /**
     * Kafka listener for invitation requests. Records that are not JSON cannot
     * be attributed to this contract and are ignored; unknown types and
     * versions are ignored with a log; an invalid producer or payload of this
     * event type is poison and is not retried; a repeated eventId is a no-op
     * inside the batch service.
     *
     * @param record the Kafka record value and trusted message headers
     */
    @KafkaListener(topics = "${users.kafka.topics.courses-events}", groupId = GROUP_ID)
    public void consumeRecord(ConsumerRecord<String, String> record) {
        try (ar.edu.utn.frc.tup.p4.usersservice.shared.events.MDCTraceContext.Scope ignored =
                     ar.edu.utn.frc.tup.p4.usersservice.shared.events.MDCTraceContext.open(
                             header(record, "traceparent"), header(record, "X-Request-Id"))) {
            JsonNode root = readRoot(record.value());
            UUID envelopeOrganizationId = root == null ? null : parseUuid(text(root.get("organization_id")));
            consume(record.value(), envelopeOrganizationId);
        }
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), java.nio.charset.StandardCharsets.UTF_8);
    }

    /** Direct entry used by contract tests that do not construct Kafka headers.
     * @param message raw serialized event
     */
    public void consume(String message) {
        consume(message, null);
    }

    private void consume(String message, UUID envelopeOrganizationId) {
        JsonNode root = readRoot(message);
        if (root == null) {
            return;
        }
        if (!contract.eventType().equals(text(root.get(EVENT_TYPE)))) {
            LOG.info("KAFKA_EVENT_UNKNOWN eventId={} eventType={}",
                    text(root.get(EVENT_ID)), text(root.get(EVENT_TYPE)));
            return;
        }
        if (!isConfiguredVersion(root)) {
            LOG.warn("KAFKA_EVENT_VERSION_UNSUPPORTED eventId={} eventType={} eventVersion={}",
                    text(root.get(EVENT_ID)), text(root.get(EVENT_TYPE)),
                    root.path(EVENT_VERSION).asText(null));
            return;
        }
        if (!contract.producer().equals(text(root.get(PRODUCER)))) {
            LOG.error("KAFKA_EVENT_PRODUCER_INVALID eventId={} eventType={} producer={}",
                    text(root.get(EVENT_ID)), text(root.get(EVENT_TYPE)), text(root.get(PRODUCER)));
            throw new CourseEventPoisonException("Cohort invitation producer does not match the contract");
        }

        UUID eventId = readEventId(root);
        CohortInvitationsRequestedPayload batch = readPayload(root.get(PAYLOAD));
        JsonNode organization = root.get("organization_id");
        if (organization != null && !organization.isNull() && envelopeOrganizationId == null) {
            throw invalidPayload("envelope organization_id is invalid");
        }
        if (envelopeOrganizationId != null && batch.organizationId() != null
                && !envelopeOrganizationId.equals(batch.organizationId())) {
            throw invalidPayload("envelope and payload organization_id do not match");
        }
        batches.handle(eventId, envelopeOrganizationId, batch);
    }

    /**
     * Parses the record. A record that is not JSON cannot be attributed to
     * this contract, so it is ignored: the poison decision for
     * {@code courses.events} belongs to {@link CourseValidationListener}.
     * Both groups dead-lettering the same record would duplicate it.
     *
     * @param message raw Kafka value
     * @return the parsed JSON, or null when the record is not JSON
     */
    private JsonNode readRoot(String message) {
        try {
            return mapper.readTree(message);
        } catch (Exception exception) {
            LOG.warn("KAFKA_EVENT_NOT_PARSED topic=courses.events reason={}",
                    exception.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * @param root parsed event whose type, version and producer already matched
     * @return the event id
     */
    private UUID readEventId(JsonNode root) {
        UUID eventId = parseUuid(text(root.get(EVENT_ID)));
        if (eventId == null) {
            LOG.error("KAFKA_EVENT_PAYLOAD_INVALID field={}", EVENT_ID);
            throw new CourseEventPoisonException("Cohort invitation eventId is missing or not a UUID");
        }
        return eventId;
    }

    /**
     * Reads the E1 payload and enforces its shape. Cursos owns the schema, so
     * anything missing or malformed is poison: retrying cannot fix it.
     *
     * @param payload the parsed {@code payload} node
     * @return the typed batch
     */
    // Rule 7 forbids the rejected value in a log and Jackson's message embeds
    // it, so dropping the cause is deliberate: see the catch below.
    @SuppressWarnings("PMD.PreserveStackTrace")
    private CohortInvitationsRequestedPayload readPayload(JsonNode payload) {
        if (payload == null || !payload.isObject()) {
            throw invalidPayload("payload is not an object");
        }
        CohortInvitationsRequestedPayload batch;
        try {
            batch = mapper.treeToValue(payload, CohortInvitationsRequestedPayload.class);
        } catch (JsonProcessingException exception) {
            // Jackson's own message embeds the rejected value (rule 7): log a
            // fixed category, the field and the exception class only. The
            // poison exception carries no cause either, so the value cannot
            // reach a framework log or the DLT stack trace through it.
            LOG.error("KAFKA_EVENT_PAYLOAD_INVALID field={} cause={}", PAYLOAD,
                    exception.getClass().getSimpleName());
            throw new CourseEventPoisonException("Cohort invitation payload cannot be read");
        }
        if (batch.batchId() == null || batch.courseCohortId() == null
                || batch.courseName() == null || batch.courseName().isBlank()
                || batch.entries() == null) {
            throw invalidPayload("payload is missing required fields");
        }
        // The contract fixes 200 entries and this service accepts up to the
        // configured ceiling: a producer that overshoots loads a transaction
        // far beyond what was agreed, so it is poison like any other schema
        // violation.
        if (batch.entries().size() > properties.maxEntriesPerEvent()) {
            throw invalidPayload("entries exceed the configured maximum");
        }
        for (InvitationEntryPayload entry : batch.entries()) {
            if (entry == null || entry.rosterEntryId() == null
                    || entry.email() == null || entry.email().isBlank()) {
                throw invalidPayload("an entry is missing its roster_entry_id or email");
            }
        }
        return batch;
    }

    /**
     * @param root parsed event
     * @return whether {@code eventVersion} is the configured one
     */
    private boolean isConfiguredVersion(JsonNode root) {
        JsonNode version = root.get(EVENT_VERSION);
        return version != null
                && version.isIntegralNumber()
                && version.intValue() == contract.eventVersion();
    }

    private static CourseEventPoisonException invalidPayload(String reason) {
        LOG.error("KAFKA_EVENT_PAYLOAD_INVALID reason={}", reason);
        return new CourseEventPoisonException("Cohort invitation " + reason);
    }

    private static UUID parseUuid(String value) {
        try {
            return value == null ? null : UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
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
