package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.listeners.CohortInvitationListener;
import ar.edu.utn.frc.tup.p4.usersservice.users.listeners.CourseEventPoisonException;
import ar.edu.utn.frc.tup.p4.usersservice.users.listeners.CourseValidationListener;
import ar.edu.utn.frc.tup.p4.usersservice.users.listeners.MailDeliveryResultListener;
import ar.edu.utn.frc.tup.p4.usersservice.users.listeners.MailDeliveryResultPoisonException;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.errors.TopicExistsException;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ExecutionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * The course-validation consumer parks failed records on {@code courses.events.DLT};
 * discarded records advance the {@code users-service} offset and never land there.
 * The invitation consumer ignores records it cannot attribute to its contract and
 * parks only its own invalid events, so no record reaches the DLT twice. The
 * delivery-result consumer does the same on {@code notifications.events.DLT}.
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CourseValidationDeadLetterIT extends AbstractIntegrationTest {

    private static final String COURSES_EVENTS = "courses.events";
    private static final String COURSES_DLT = "courses.events.DLT";
    private static final String USERS_EVENTS = "users.events";
    private static final String NOTIFICATIONS_EVENTS = "notifications.events";
    private static final String NOTIFICATIONS_DLT = "notifications.events.DLT";
    private static final String IDENTITY_AUDIT_EVENTS = "identity.audit.events";
    private static final String GROUP = "users-service";
    private static final String INVITATIONS_GROUP = "users-service-invitations";
    private static final String DELIVERY_GROUP = "users-service-invitation-delivery";
    private static final String PRODUCER = "tema-02-cursos-matricula";
    private static final String COHORT_ID = "0b6f3c2e-1d4a-4c8e-9f51-7a2d3e4b5c60";
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    /** More partitions than the single-partition DLT, so the source partition may not exist there. */
    private static final int SOURCE_PARTITIONS = 3;
    private static final Duration RETRY_BUDGET = Duration.ofSeconds(20);
    private static final Duration POISON_BUDGET = Duration.ofSeconds(10);

    private static final KafkaContainer KAFKA =
            new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));

    static {
        KAFKA.start();
        createTopics();
    }

    @DynamicPropertySource
    static void broker(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired private KafkaTemplate<String, String> kafka;
    @Autowired private KafkaListenerEndpointRegistry registry;
    @Autowired private OutboxRepository outbox;

    @MockitoSpyBean
    private UserRepository users;

    @MockitoSpyBean
    private CourseValidationListener listener;

    @MockitoSpyBean
    private CohortInvitationListener invitations;

    @MockitoSpyBean
    private MailDeliveryResultListener deliveryResults;

    @BeforeEach
    void startListener() throws InterruptedException {
        assertThat(registry.getListenerContainers()).isNotEmpty();
        for (MessageListenerContainer container : registry.getListenerContainers()) {
            if (!container.isRunning()) {
                container.start();
            }
        }
        long deadline = System.currentTimeMillis() + Duration.ofSeconds(20).toMillis();
        boolean assigned = false;
        while (System.currentTimeMillis() < deadline) {
            assigned = registry.getListenerContainers().stream().anyMatch(container -> {
                var partitions = container.getAssignedPartitions();
                return partitions != null && !partitions.isEmpty();
            });
            if (assigned) {
                break;
            }
            Thread.sleep(200);
        }
        assertThat(assigned).isTrue();
    }

    @Test
    void aMissingStudentIsRetriedThreeTimesThenDeadLetteredOnce() throws Exception {
        UUID userId = UUID.randomUUID();
        String key = userId.toString();
        String message = envelope(UUID.randomUUID(), userId, "ROSTER_MATCH", PRODUCER, 1);
        long outboxBefore = outbox.count();

        try (KafkaConsumer<String, String> deadLetters = consumer(COURSES_DLT);
                KafkaConsumer<String, String> domain = domainConsumer()) {
            seekToEnd(deadLetters);
            seekToEnd(domain);
            int partition = publish(key, message);

            List<ConsumerRecord<String, String>> records = pollForKey(deadLetters, key, RETRY_BUDGET);
            assertThat(records).hasSize(1);
            assertDeadLetter(records.getFirst(), key, partition, message, IllegalStateException.class);
            verify(listener, times(4)).consumeRecord(org.mockito.ArgumentMatchers.argThat(record ->
                    message.equals(record.value())));
            assertThat(outbox.count()).isEqualTo(outboxBefore);
            assertThat(pollAny(domain, Duration.ofSeconds(1))).isEmpty();
        }
    }

    @Test
    void aDatabaseFailureIsRetriedThreeTimesThenDeadLetteredOnce() throws Exception {
        UUID userId = UUID.randomUUID();
        doThrow(new DataAccessResourceFailureException("db down"))
                .when(users).findByIdAndDeletedAtIsNull(userId);
        String key = userId.toString();
        String message = envelope(UUID.randomUUID(), userId, "ROSTER_MATCH", PRODUCER, 1);

        try (KafkaConsumer<String, String> deadLetters = consumer(COURSES_DLT)) {
            seekToEnd(deadLetters);
            int partition = publish(key, message);

            List<ConsumerRecord<String, String>> records = pollForKey(deadLetters, key, RETRY_BUDGET);
            assertThat(records).hasSize(1);
            assertDeadLetter(records.getFirst(), key, partition, message,
                    DataAccessResourceFailureException.class);
            verify(listener, times(4)).consumeRecord(org.mockito.ArgumentMatchers.argThat(record ->
                    message.equals(record.value())));
        }
    }

    @Test
    void aStudentStillPendingEmailIsRetriedThreeTimesThenDeadLetteredOnce() throws Exception {
        // Pins today's behavior: STUDENT_ENROLLED for an account that has not
        // verified its email is an invalid transition, not a discard.
        User user = User.createForOrganization(TUP_ID, "Ana", "P",
                "dlq-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", Role.STUDENT, "v1");
        user = users.saveAndFlush(user);
        assertThat(user.getAccountStatus()).isEqualTo(AccountStatus.PENDING_EMAIL);
        String key = user.getId().toString();
        String message = envelope(UUID.randomUUID(), user.getId(), "MANUAL_TEACHER", PRODUCER, 1);

        try (KafkaConsumer<String, String> deadLetters = consumer(COURSES_DLT)) {
            seekToEnd(deadLetters);
            int partition = publish(key, message);

            List<ConsumerRecord<String, String>> records = pollForKey(deadLetters, key, RETRY_BUDGET);
            assertThat(records).hasSize(1);
            assertDeadLetter(records.getFirst(), key, partition, message, InvalidTransitionException.class);
            verify(listener, times(4)).consumeRecord(org.mockito.ArgumentMatchers.argThat(record ->
                    message.equals(record.value())));
            assertThat(users.findById(user.getId()).orElseThrow().getAccountStatus())
                    .isEqualTo(AccountStatus.PENDING_EMAIL);
            assertThat(enablingMails(user)).isZero();
        }
    }

    @Test
    void aRecordFromAPartitionMissingInTheDltIsStillDeadLettered() throws Exception {
        int missingInDlt = SOURCE_PARTITIONS - 1;
        String key = UUID.randomUUID().toString();
        String message = invalidPayload(UUID.randomUUID());

        try (KafkaConsumer<String, String> deadLetters = consumer(COURSES_DLT)) {
            seekToEnd(deadLetters);
            int partition = kafka.send(COURSES_EVENTS, missingInDlt, key, message)
                    .get(10, java.util.concurrent.TimeUnit.SECONDS).getRecordMetadata().partition();
            assertThat(partition).isEqualTo(missingInDlt);

            List<ConsumerRecord<String, String>> records = pollForKey(deadLetters, key, POISON_BUDGET);
            assertThat(records).hasSize(1);
            assertThat(records.getFirst().partition()).isLessThan(missingInDlt);
            assertDeadLetter(records.getFirst(), key, partition, message, CourseEventPoisonException.class);
        }
    }

    @Test
    void anInvalidPayloadIsDeadLetteredWithoutRetries() throws Exception {
        assertPoisonOnce(invalidPayload(UUID.randomUUID()));
    }

    @Test
    void invalidJsonIsDeadLetteredWithoutRetries() throws Exception {
        assertPoisonOnce("{");
    }

    @Test
    void anInvalidProducerIsDeadLetteredWithoutRetries() throws Exception {
        assertPoisonOnce(envelope(UUID.randomUUID(), UUID.randomUUID(), "ROSTER_MATCH", "other-service", 1));
    }

    @Test
    void anInvalidInvitationEventIsDeadLetteredWithoutRetries() throws Exception {
        // The invitation listener owns the poison decision for its own type:
        // one DLT copy, no retries, while the course-validation listener
        // discards the record as an unknown type.
        String key = UUID.randomUUID().toString();
        String message = invitationEnvelope(UUID.randomUUID(), "other-service");

        try (KafkaConsumer<String, String> deadLetters = consumer(COURSES_DLT)) {
            seekToEnd(deadLetters);
            int partition = publish(key, message);

            List<ConsumerRecord<String, String>> records = pollForKey(deadLetters, key, POISON_BUDGET);
            assertThat(records).hasSize(1);
            assertDeadLetter(records.getFirst(), key, partition, message,
                    CourseEventPoisonException.class, INVITATIONS_GROUP);
            verify(invitations, timeout(5_000).times(1)).consumeRecord(org.mockito.ArgumentMatchers.argThat(record ->
                    message.equals(record.value())));
            verify(listener, timeout(5_000).times(1)).consumeRecord(org.mockito.ArgumentMatchers.argThat(record ->
                    message.equals(record.value())));
        }
    }

    @Test
    void anAttributableInvitationWithAnInvalidPayloadIsDeadLetteredWithoutRetries() throws Exception {
        // Correct type, version and producer but an invalid payload: exactly
        // then the invitation listener owns the poison decision. Unreadable
        // JSON stays with CourseValidationListener, so no record is written to
        // the DLT twice.
        String key = UUID.randomUUID().toString();
        String message = invalidInvitationPayload(UUID.randomUUID());

        try (KafkaConsumer<String, String> deadLetters = consumer(COURSES_DLT)) {
            seekToEnd(deadLetters);
            int partition = publish(key, message);

            List<ConsumerRecord<String, String>> records = pollForKey(deadLetters, key, POISON_BUDGET);
            assertThat(records).hasSize(1);
            assertDeadLetter(records.getFirst(), key, partition, message,
                    CourseEventPoisonException.class, INVITATIONS_GROUP);
            verify(invitations, timeout(5_000).times(1)).consumeRecord(org.mockito.ArgumentMatchers.argThat(record ->
                    message.equals(record.value())));
            verify(listener, timeout(5_000).times(1)).consumeRecord(org.mockito.ArgumentMatchers.argThat(record ->
                    message.equals(record.value())));
        }
    }

    @Test
    void anInvalidDeliveryResultIsDeadLetteredToTheNotificationsDltWithoutRetries() throws Exception {
        // Its own type, version and payload, but a producer that is not
        // Notifications: retrying changes nothing, so it is parked at once.
        String key = UUID.randomUUID().toString();
        String message = deliveryResultEnvelope(UUID.randomUUID(), "other-service");

        try (KafkaConsumer<String, String> deadLetters = consumer(NOTIFICATIONS_DLT)) {
            seekToEnd(deadLetters);
            int partition = publishTo(NOTIFICATIONS_EVENTS, key, message);

            List<ConsumerRecord<String, String>> records = pollForKey(deadLetters, key, POISON_BUDGET);
            assertThat(records).hasSize(1);
            assertDeadLetter(records.getFirst(), key, partition, message,
                    MailDeliveryResultPoisonException.class, NOTIFICATIONS_EVENTS, DELIVERY_GROUP);
            verify(deliveryResults, timeout(5_000).times(1)).consume(message);
        }
    }

    @Test
    void anInvalidUserIdIsDeadLetteredWithoutRetries() throws Exception {
        String message = """
                {"event_id":"%s","event_type":"STUDENT_ENROLLED","event_version":1,
                 "timestamp":"2026-09-07T12:00:00Z","producer":"%s",
                 "payload":{"student_id":"not-a-uuid","validation_type":"ROSTER_MATCH","course_cohort_id":"%s"}}
                """.formatted(UUID.randomUUID(), PRODUCER, COHORT_ID);
        assertPoisonOnce(message);
    }

    @Test
    void aCourseActivationEventWithoutOrganizationIsDeadLetteredBeforeIdempotency() throws Exception {
        User user = pendingCourse("dlq-no-org-" + UUID.randomUUID() + "@utn.edu.ar");
        String message = """
                {"event_id":"%s","event_type":"STUDENT_ENROLLED","event_version":1,
                 "timestamp":"2026-09-07T12:00:00Z","producer":"%s",
                 "payload":{"student_id":"%s","validation_type":"ROSTER_MATCH","course_cohort_id":"%s"}}
                """.formatted(UUID.randomUUID(), PRODUCER, user.getId(), COHORT_ID);

        assertPoisonOnce(message);
        assertThat(users.findById(user.getId()).orElseThrow().getAccountStatus())
                .isEqualTo(AccountStatus.PENDING_COURSE);
    }

    @Test
    void discardedEventsAreNotDeadLetteredAndTheOffsetAdvances() throws Exception {
        User user = pendingCourse("dlq-" + UUID.randomUUID() + "@utn.edu.ar");
        String foreign = eventOfType("COURSE_ARCHIVED");
        String missingVersion = """
                {"event_id":"%s","event_type":"STUDENT_ENROLLED",
                 "timestamp":"2026-09-07T12:00:00Z","producer":"%s",
                 "payload":{"student_id":"%s","validation_type":"ROSTER_MATCH","course_cohort_id":"%s"}}
                """.formatted(UUID.randomUUID(), PRODUCER, user.getId(), COHORT_ID);
        String badVersion = envelope(UUID.randomUUID(), user.getId(), "ROSTER_MATCH", PRODUCER, 2);
        String notEnabling = envelope(UUID.randomUUID(), user.getId(), "UNRECOGNISED_TYPE", PRODUCER, 1);
        UUID eventId = UUID.randomUUID();
        String enabling = envelope(eventId, user.getId(), "ROSTER_MATCH", PRODUCER, 1);
        String duplicate = envelope(eventId, user.getId(), "ROSTER_MATCH", PRODUCER, 1);
        String alreadyActive = envelope(UUID.randomUUID(), user.getId(), "ROSTER_MATCH", PRODUCER, 1);
        String key = user.getId().toString();

        try (KafkaConsumer<String, String> deadLetters = consumer(COURSES_DLT);
                KafkaConsumer<String, String> domain = domainConsumer()) {
            seekToEnd(deadLetters);
            seekToEnd(domain);
            publish(key, foreign);
            publish(key, missingVersion);
            publish(key, badVersion);
            publish(key, notEnabling);
            publish(key, enabling);
            publish(key, duplicate);
            publish(key, alreadyActive);

            awaitActive(user);
            assertThat(enablingMails(user)).isEqualTo(1);
            assertThat(pollForKey(deadLetters, key, Duration.ofSeconds(2))).isEmpty();
            assertThat(pollAny(domain, Duration.ofSeconds(1))).isEmpty();
        }
    }

    private void assertPoisonOnce(String message) throws Exception {
        String key = UUID.randomUUID().toString();
        try (KafkaConsumer<String, String> deadLetters = consumer(COURSES_DLT)) {
            seekToEnd(deadLetters);
            int partition = publish(key, message);

            List<ConsumerRecord<String, String>> records = pollForKey(deadLetters, key, POISON_BUDGET);
            assertThat(records).hasSize(1);
            assertDeadLetter(records.getFirst(), key, partition, message, CourseEventPoisonException.class);
            verify(listener, times(1)).consumeRecord(org.mockito.ArgumentMatchers.argThat(record ->
                    message.equals(record.value())));
            // The invitation group reads the same record and must let it go:
            // a second consume or an exception would write a second DLT copy.
            verify(invitations, timeout(5_000).times(1)).consumeRecord(org.mockito.ArgumentMatchers.argThat(record ->
                    message.equals(record.value())));
        }
    }

    private int publish(String key, String value) throws Exception {
        return publishTo(COURSES_EVENTS, key, value);
    }

    private int publishTo(String topic, String key, String value) throws Exception {
        return kafka.send(topic, key, value).get(10, java.util.concurrent.TimeUnit.SECONDS)
                .getRecordMetadata().partition();
    }

    private void awaitActive(User user) throws InterruptedException {
        long deadline = System.currentTimeMillis() + Duration.ofSeconds(15).toMillis();
        AccountStatus status = AccountStatus.PENDING_COURSE;
        while (System.currentTimeMillis() < deadline) {
            status = users.findById(user.getId()).orElseThrow().getAccountStatus();
            if (status == AccountStatus.ACTIVE) {
                return;
            }
            Thread.sleep(200);
        }
        assertThat(status).isEqualTo(AccountStatus.ACTIVE);
    }

    private long enablingMails(User user) {
        return outbox.findAll().stream()
                .filter(event -> EmailType.WHITELISTING_RESOLVED.eventType().equals(event.getEventType())
                        && user.getId().equals(event.getAggregateId()))
                .count();
    }

    private User pendingCourse(String email) {
        User user = User.createForOrganization(TUP_ID, "Ana", "P", email, "$2a$12$h", Role.STUDENT, "v1");
        user.activate();
        return users.saveAndFlush(user);
    }

    private static String envelope(UUID eventId, UUID userId, String result, String producer, int version) {
        return """
                {"event_id":"%s","event_type":"STUDENT_ENROLLED","event_version":%d,
                 "timestamp":"2026-09-07T12:00:00Z","producer":"%s",
                 "organization_id":"%s",
                 "payload":{"enrollment_id":"%s","course_cohort_id":"%s","student_id":"%s",
                            "validation_type":"%s","enrolled_at":"2026-09-07T11:59:00Z"}}
                """.formatted(eventId, version, producer, TUP_ID, UUID.randomUUID(), COHORT_ID, userId, result);
    }

    private static String eventOfType(String eventType) {
        return """
                {"event_id":"%s","event_type":"%s","event_version":1,
                 "timestamp":"2026-09-07T12:00:00Z","producer":"%s",
                 "payload":{"student_id":"%s","validation_type":"ARCHIVED","course_cohort_id":"%s"}}
                """.formatted(UUID.randomUUID(), eventType, PRODUCER, UUID.randomUUID(), COHORT_ID);
    }

    private static String invalidPayload(UUID eventId) {
        return """
                {"event_id":"%s","event_type":"STUDENT_ENROLLED","event_version":1,
                 "timestamp":"2026-09-07T12:00:00Z","producer":"%s",
                 "payload":{"validation_type":"ROSTER_MATCH"}}
                """.formatted(eventId, PRODUCER);
    }

    private static String invitationEnvelope(UUID eventId, String producer) {
        return """
                {"event_id":"%s","event_type":"COHORT_INVITATIONS_REQUESTED","event_version":1,
                 "timestamp":"2026-10-06T12:00:00Z","producer":"%s",
                 "payload":{"batch_id":"%s","course_cohort_id":"%s","course_name":"Programacion IV",
                            "link_ttl_seconds":604800,"resend":false,
                            "entries":[{"roster_entry_id":"%s","email":"invitee@utn.edu.ar"}]}}
                """.formatted(eventId, producer, UUID.randomUUID(), COHORT_ID, UUID.randomUUID());
    }

    private static String deliveryResultEnvelope(UUID eventId, String producer) {
        return """
                {"event_id":"%s","event_type":"MAIL_DELIVERY_RESULT","event_version":1,
                 "timestamp":"2026-10-20T12:00:00Z","producer":"%s",
                 "payload":{"mail_event_id":"%s","recipient":"invitee@utn.edu.ar",
                            "occurred_at":"2026-10-20T12:00:00Z","status":"SENT","reason":null}}
                """.formatted(eventId, producer, UUID.randomUUID());
    }

    private static String invalidInvitationPayload(UUID eventId) {
        return """
                {"event_id":"%s","event_type":"COHORT_INVITATIONS_REQUESTED","event_version":1,
                 "timestamp":"2026-10-06T12:00:00Z","producer":"%s",
                 "payload":{"course_cohort_id":"%s","course_name":"Programacion IV",
                            "link_ttl_seconds":604800,"resend":false,"entries":[]}}
                """.formatted(eventId, PRODUCER, COHORT_ID);
    }

    private void assertDeadLetter(ConsumerRecord<String, String> deadLetter, String key, int partition,
                                  String value, Class<? extends Throwable> cause) {
        assertDeadLetter(deadLetter, key, partition, value, cause, GROUP);
    }

    private void assertDeadLetter(ConsumerRecord<String, String> deadLetter, String key, int partition,
                                  String value, Class<? extends Throwable> cause, String group) {
        assertDeadLetter(deadLetter, key, partition, value, cause, COURSES_EVENTS, group);
    }

    private void assertDeadLetter(ConsumerRecord<String, String> deadLetter, String key, int partition,
                                  String value, Class<? extends Throwable> cause, String topic,
                                  String group) {
        assertThat(deadLetter.key()).isEqualTo(key);
        // The producer picks the physical DLT partition; the source one travels in the header.
        assertThat(deadLetter.value()).isEqualTo(value);
        assertThat(header(deadLetter, KafkaHeaders.DLT_ORIGINAL_TOPIC)).isEqualTo(topic);
        assertThat(headerInt(deadLetter, KafkaHeaders.DLT_ORIGINAL_PARTITION)).isEqualTo(partition);
        assertThat(header(deadLetter, KafkaHeaders.DLT_ORIGINAL_CONSUMER_GROUP)).isEqualTo(group);
        String reported = header(deadLetter, KafkaHeaders.DLT_EXCEPTION_FQCN) + " "
                + header(deadLetter, KafkaHeaders.DLT_EXCEPTION_CAUSE_FQCN);
        assertThat(reported).contains(cause.getName());
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        assertThat(header).as(name).isNotNull();
        return new String(header.value(), StandardCharsets.UTF_8);
    }

    private static int headerInt(ConsumerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        assertThat(header).as(name).isNotNull();
        return ByteBuffer.wrap(header.value()).getInt();
    }

    private KafkaConsumer<String, String> consumer(String topic) {
        KafkaConsumer<String, String> consumer = new KafkaConsumer<>(consumerProperties());
        consumer.subscribe(List.of(topic));
        return consumer;
    }

    private KafkaConsumer<String, String> domainConsumer() {
        KafkaConsumer<String, String> consumer = new KafkaConsumer<>(consumerProperties());
        consumer.subscribe(List.of(USERS_EVENTS, NOTIFICATIONS_EVENTS, IDENTITY_AUDIT_EVENTS));
        return consumer;
    }

    private Properties consumerProperties() {
        Properties properties = new Properties();
        properties.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        properties.put(ConsumerConfig.GROUP_ID_CONFIG, "dlq-assert-" + UUID.randomUUID());
        properties.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        properties.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        properties.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        properties.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        return properties;
    }

    private void seekToEnd(KafkaConsumer<String, String> consumer) {
        long deadline = System.currentTimeMillis() + Duration.ofSeconds(10).toMillis();
        while (consumer.assignment().isEmpty() && System.currentTimeMillis() < deadline) {
            consumer.poll(Duration.ofMillis(200));
        }
        assertThat(consumer.assignment()).isNotEmpty();
        consumer.seekToEnd(consumer.assignment());
        // seekToEnd is lazy: position() resolves it now, so a dead letter written
        // right after the next publish cannot land before the consumer's position.
        consumer.assignment().forEach(consumer::position);
    }

    private List<ConsumerRecord<String, String>> pollAny(
            KafkaConsumer<String, String> consumer, Duration timeout) {
        List<ConsumerRecord<String, String>> records = new ArrayList<>();
        long deadline = System.currentTimeMillis() + timeout.toMillis();
        while (System.currentTimeMillis() < deadline) {
            consumer.poll(Duration.ofMillis(200)).forEach(records::add);
        }
        return records;
    }

    private List<ConsumerRecord<String, String>> pollForKey(
            KafkaConsumer<String, String> consumer, String key, Duration timeout) {
        List<ConsumerRecord<String, String>> matched = new ArrayList<>();
        long deadline = System.currentTimeMillis() + timeout.toMillis();
        while (System.currentTimeMillis() < deadline) {
            consumer.poll(Duration.ofMillis(200)).forEach(record -> {
                if (key.equals(record.key())) {
                    matched.add(record);
                }
            });
            if (!matched.isEmpty() && System.currentTimeMillis() + 500 >= deadline) {
                break;
            }
            if (matched.size() == 1) {
                long extra = System.currentTimeMillis() + 500;
                while (System.currentTimeMillis() < extra) {
                    consumer.poll(Duration.ofMillis(200)).forEach(record -> {
                        if (key.equals(record.key())) {
                            matched.add(record);
                        }
                    });
                }
                break;
            }
        }
        return matched;
    }

    private static void createTopics() {
        try (AdminClient admin = AdminClient.create(Map.of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(
                    new NewTopic(COURSES_EVENTS, SOURCE_PARTITIONS, (short) 1),
                    new NewTopic(COURSES_DLT, 1, (short) 1),
                    new NewTopic(USERS_EVENTS, 1, (short) 1),
                    new NewTopic(NOTIFICATIONS_EVENTS, 1, (short) 1),
                    new NewTopic(NOTIFICATIONS_DLT, 1, (short) 1),
                    new NewTopic(IDENTITY_AUDIT_EVENTS, 1, (short) 1))).all().get();
        } catch (ExecutionException exception) {
            if (!(exception.getCause() instanceof TopicExistsException)) {
                throw new IllegalStateException(exception);
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }
}
